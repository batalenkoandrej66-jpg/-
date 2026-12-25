package com.example.data.remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.data.local.PcProfileEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class PulseDeckWsClient(
    private val baseClient: OkHttpClient
) : RemoteClient {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<RemoteSessionState>(RemoteSessionState.Disconnected)
    override val state: StateFlow<RemoteSessionState> = _state.asStateFlow()

    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var serverName: String = "PC Host"
    @Volatile
    private var remoteWidth: Int = 1280
    @Volatile
    private var remoteHeight: Int = 720
    @Volatile
    private var currentFrame: Bitmap? = null
    @Volatile
    private var closedByClient: Boolean = false

    private val frameCounter = AtomicInteger(0)
    private val lastFpsTickMs = AtomicLong(0L)
    private val measuredFps = AtomicInteger(0)
    private val measuredLatencyMs = AtomicInteger(-1)
    private val pendingPingSentAt = AtomicLong(0L)
    private var heartbeatJob: Job? = null
    private var decoderJob: Job? = null
    private val latestFrameBytes = AtomicReference<ByteArray?>(null)
    private val frameSignal = Channel<Unit>(capacity = Channel.CONFLATED)
    private val bitmapRing = arrayOfNulls<Bitmap>(3)
    private var bitmapRingIdx = 0

    @Volatile
    private var lastMouseAbsSentMs = 0L
    @Volatile
    private var lastMouseRelSentMs = 0L
    private var pendingRelLock = Any()
    private var pendingRelDx = 0f
    private var pendingRelDy = 0f

    private val wsClient: OkHttpClient by lazy {
        baseClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    override suspend fun connect(profile: PcProfileEntity) {
        disconnectInternal()
        closedByClient = false
        serverName = profile.name
        frameCounter.set(0)
        measuredFps.set(0)
        measuredLatencyMs.set(-1)
        lastFpsTickMs.set(System.currentTimeMillis())

        val parsed = NetworkValidators.parseEndpoint(profile.ipAddress, profile.port, profile.useTls)
        val cleanHost = parsed.host
        val effectivePort = parsed.port ?: if (parsed.useTls) 443 else profile.port
        val useTls = parsed.useTls || effectivePort == 443

        if (cleanHost.equals("127.0.0.1", ignoreCase = true) || cleanHost.equals("localhost", ignoreCase = true)) {
            _state.value = RemoteSessionState.Error(
                title = "Указан локальный адрес телефона",
                message = "Адрес $cleanHost указывает на сам телефон, а не на ПК.\n\nОткройте PulseDeckHost.exe на компьютере и введите его Wi-Fi IP или ссылку wss:// для интернета."
            )
            return
        }

        val scheme = if (useTls) "wss" else "ws"
        val portSuffix = if (useTls && effectivePort == 443) "" else ":$effectivePort"
        val endpoint = "$scheme://$cleanHost$portSuffix/stream"
        val targetLabel = if (useTls && effectivePort == 443) cleanHost else "$cleanHost:$effectivePort"
        _state.value = RemoteSessionState.Connecting(targetLabel)

        val request = Request.Builder()
            .url(endpoint)
            .build()

        val quality = profile.qualityEnum
        webSocket = wsClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                _state.value = RemoteSessionState.Authenticating(
                    if (useTls) "Интернет TLS (wss://)" else "PulseDeck WebSocket"
                )
                val hello = JSONObject().apply {
                    put("type", "hello")
                    put("password", profile.password)
                    put("quality", quality.jpegQuality)
                    put("max_width", quality.maxWidth)
                    put("fps", profile.targetFps)
                }
                ws.send(hello.toString())
                startHeartbeat(ws)
                startFrameDecoder()
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleJsonMessage(text)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                latestFrameBytes.set(bytes.toByteArray())
                frameSignal.trySend(Unit)
                ws.send("""{"type":"ack"}""")
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(code, reason)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                stopHeartbeat()
                if (!closedByClient) {
                    _state.value = RemoteSessionState.Error(
                        title = "Соединение закрыто",
                        message = reason.ifBlank { "Хост завершил сессию (код $code)." }
                    )
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                stopHeartbeat()
                if (!closedByClient) {
                    val friendly = when {
                        t is java.net.UnknownHostException || t.message?.contains("Unable to resolve host", ignoreCase = true) == true ->
                            "Адрес $cleanHost не найден.\n\nЕсли это ссылка Cloudflare Tunnel (trycloudflare.com), убедитесь, что туннель на ПК включён — при перезапуске ссылка обновляется."
                        t.message?.contains("refused", ignoreCase = true) == true ->
                            "ПК отклонил подключение на порту $effectivePort.\n\n1. Убедитесь, что в PulseDeckHost.exe нажато «Запустить сервер».\n2. Нажмите на ПК «Открыть порт в Брандмауэре».\n3. Для интернета включите «Интернет-туннель (wss://)»."
                        t.message?.contains("timed out", ignoreCase = true) == true ->
                            "Таймаут подключения к $targetLabel.\n\n• Дома: телефон и ПК должны быть в одном Wi-Fi.\n• Далеко от дома: включите «Интернет-туннель» в PulseDeckHost.exe и вставьте wss:// ссылку."
                        t.message?.contains("No route", ignoreCase = true) == true ||
                            t.message?.contains("ENETUNREACH", ignoreCase = true) == true ->
                            "ПК недоступен из текущей сети.\n\nДля подключения через 4G/5G или другой Wi-Fi используйте wss:// интернет-туннель из PulseDeckHost.exe."
                        else ->
                            t.localizedMessage ?: "Не удалось подключиться к $targetLabel."
                    }
                    _state.value = RemoteSessionState.Error(
                        title = "Нет соединения с ПК",
                        message = friendly
                    )
                }
            }
        })
    }

    private fun startHeartbeat(ws: WebSocket) {
        stopHeartbeat()
        heartbeatJob = scope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                pendingPingSentAt.set(now)
                val ping = JSONObject().apply {
                    put("type", "ping")
                    put("ts", now)
                }
                ws.send(ping.toString())
                delay(1000)
            }
        }
    }

    private fun stopHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    private fun startFrameDecoder() {
        decoderJob?.cancel()
        decoderJob = scope.launch(Dispatchers.Default) {
            for (@Suppress("UNUSED_VARIABLE") ignored in frameSignal) {
                if (closedByClient) break
                val data = latestFrameBytes.getAndSet(null) ?: continue
                handleVideoFrame(data)
            }
        }
    }

    private fun stopFrameDecoder() {
        decoderJob?.cancel()
        decoderJob = null
        latestFrameBytes.set(null)
    }

    private fun handleJsonMessage(text: String) {
        runCatching {
            val json = JSONObject(text)
            when (json.optString("type")) {
                "welcome", "ready" -> {
                    serverName = json.optString("host", serverName)
                    remoteWidth = json.optInt("width", remoteWidth).coerceAtLeast(1)
                    remoteHeight = json.optInt("height", remoteHeight).coerceAtLeast(1)
                    _state.value = RemoteSessionState.Streaming(
                        frame = currentFrame,
                        remoteWidth = remoteWidth,
                        remoteHeight = remoteHeight,
                        fps = measuredFps.get(),
                        latencyMs = measuredLatencyMs.get(),
                        serverName = serverName
                    )
                }
                "pong" -> {
                    val sent = json.optLong("ts", pendingPingSentAt.get())
                    val rtt = (System.currentTimeMillis() - sent).toInt().coerceAtLeast(1)
                    measuredLatencyMs.set(rtt)
                    val cur = _state.value
                    if (cur is RemoteSessionState.Streaming) {
                        _state.value = cur.copy(latencyMs = rtt)
                    }
                }
                "error" -> {
                    closedByClient = true
                    stopHeartbeat()
                    webSocket?.close(1000, "auth error")
                    _state.value = RemoteSessionState.Error(
                        title = "Ошибка хоста",
                        message = json.optString("message", "Неверный пароль или отказ сервера.")
                    )
                }
            }
        }
    }

    private fun handleVideoFrame(data: ByteArray) {
        if (data.isEmpty()) return
        try {
            val reusable = bitmapRing[bitmapRingIdx]
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
                if (reusable != null && !reusable.isRecycled) {
                    inBitmap = reusable
                    inSampleSize = 1
                }
            }
            val bitmap = try {
                BitmapFactory.decodeByteArray(data, 0, data.size, opts)
            } catch (_: IllegalArgumentException) {
                val fallbackOpts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inMutable = true
                }
                BitmapFactory.decodeByteArray(data, 0, data.size, fallbackOpts)
            } ?: return

            bitmapRing[bitmapRingIdx] = bitmap
            bitmapRingIdx = (bitmapRingIdx + 1) % bitmapRing.size
            remoteWidth = bitmap.width
            remoteHeight = bitmap.height
            currentFrame = bitmap

            val count = frameCounter.incrementAndGet()
            val now = System.currentTimeMillis()
            val elapsed = now - lastFpsTickMs.get()
            if (elapsed >= 1000L) {
                val fps = ((count * 1000L) / elapsed.coerceAtLeast(1L)).toInt()
                measuredFps.set(fps)
                frameCounter.set(0)
                lastFpsTickMs.set(now)
            }

            _state.value = RemoteSessionState.Streaming(
                frame = bitmap,
                remoteWidth = remoteWidth,
                remoteHeight = remoteHeight,
                fps = measuredFps.get(),
                latencyMs = measuredLatencyMs.get(),
                serverName = serverName
            )
        } catch (_: OutOfMemoryError) {
            System.gc()
        } catch (_: Exception) {
            // Skip malformed frame cleanly
        }
    }

    override fun sendInput(event: RemoteInputEvent) {
        val ws = webSocket ?: return
        val payload = JSONObject()
        when (event) {
            is RemoteInputEvent.MouseMoveAbsolute -> {
                val now = System.currentTimeMillis()
                if (now - lastMouseAbsSentMs < 18L) return
                lastMouseAbsSentMs = now
                payload.put("type", "mouse_abs")
                payload.put("x", event.normX.coerceIn(0f, 1f).toDouble())
                payload.put("y", event.normY.coerceIn(0f, 1f).toDouble())
            }
            is RemoteInputEvent.MouseMoveRelative -> {
                val now = System.currentTimeMillis()
                val sendDx: Float
                val sendDy: Float
                synchronized(pendingRelLock) {
                    pendingRelDx += event.dx
                    pendingRelDy += event.dy
                    if (now - lastMouseRelSentMs < 14L) return
                    lastMouseRelSentMs = now
                    sendDx = pendingRelDx
                    sendDy = pendingRelDy
                    pendingRelDx = 0f
                    pendingRelDy = 0f
                }
                if (sendDx == 0f && sendDy == 0f) return
                payload.put("type", "mouse_rel")
                payload.put("dx", sendDx.toDouble())
                payload.put("dy", sendDy.toDouble())
            }
            is RemoteInputEvent.MouseButtonState -> {
                flushPendingRelativeMouse(ws)
                payload.put("type", "mouse_btn")
                payload.put("button", event.button.name.lowercase())
                payload.put("pressed", event.pressed)
            }
            is RemoteInputEvent.MouseClick -> {
                flushPendingRelativeMouse(ws)
                payload.put("type", "mouse_click")
                payload.put("button", event.button.name.lowercase())
            }
            is RemoteInputEvent.MouseScroll -> {
                payload.put("type", "mouse_scroll")
                payload.put("dy", event.deltaY.toDouble())
            }
            is RemoteInputEvent.KeyState -> {
                payload.put("type", "key")
                payload.put("key", event.key.lowercase())
                payload.put("pressed", event.pressed)
            }
            is RemoteInputEvent.GamepadButtonState -> {
                payload.put("type", "gp_btn")
                payload.put("button", event.button.name)
                payload.put("pressed", event.pressed)
            }
            is RemoteInputEvent.GamepadStick -> {
                payload.put("type", "gp_stick")
                payload.put("stick", event.stick)
                payload.put("x", event.x.coerceIn(-1f, 1f).toDouble())
                payload.put("y", event.y.coerceIn(-1f, 1f).toDouble())
            }
            is RemoteInputEvent.GamepadTrigger -> {
                payload.put("type", "gp_trigger")
                payload.put("side", event.side)
                payload.put("value", event.value.coerceIn(0f, 1f).toDouble())
            }
            is RemoteInputEvent.ShortcutCombo -> {
                payload.put("type", "shortcut")
                payload.put("keys", JSONArray(event.shortcut.keys))
            }
            is RemoteInputEvent.TextInput -> {
                payload.put("type", "text")
                payload.put("value", event.text)
            }
            is RemoteInputEvent.ConfigUpdate -> {
                payload.put("type", "config")
                payload.put("quality", event.jpegQuality)
                payload.put("max_width", event.maxWidth)
                payload.put("fps", event.targetFps)
            }
            RemoteInputEvent.ResetAll -> {
                payload.put("type", "reset_all")
            }
        }
        ws.send(payload.toString())
    }

    private fun flushPendingRelativeMouse(ws: WebSocket) {
        val sendDx: Float
        val sendDy: Float
        synchronized(pendingRelLock) {
            sendDx = pendingRelDx
            sendDy = pendingRelDy
            pendingRelDx = 0f
            pendingRelDy = 0f
        }
        if (sendDx != 0f || sendDy != 0f) {
            ws.send(
                JSONObject().apply {
                    put("type", "mouse_rel")
                    put("dx", sendDx.toDouble())
                    put("dy", sendDy.toDouble())
                }.toString()
            )
        }
    }

    override fun disconnect(reason: String) {
        closedByClient = true
        disconnectInternal()
        _state.value = RemoteSessionState.Disconnected
    }

    private fun disconnectInternal() {
        stopHeartbeat()
        stopFrameDecoder()
        runCatching {
            webSocket?.send(JSONObject().put("type", "reset_all").toString())
            webSocket?.close(1000, "client disconnect")
        }
        webSocket = null
        currentFrame = null
        for (i in bitmapRing.indices) {
            bitmapRing[i] = null
        }
    }

    fun release() {
        disconnect()
        scope.cancel()
    }
}
