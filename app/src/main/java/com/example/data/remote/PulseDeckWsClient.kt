package com.example.data.remote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import com.example.data.local.PcProfileEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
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
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class PulseDeckWsClient(
    private val baseClient: OkHttpClient,
    private val appContext: Context? = null
) : RemoteClient {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<RemoteSessionState>(RemoteSessionState.Disconnected)
    override val state: StateFlow<RemoteSessionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<RemoteSessionEvent>(extraBufferCapacity = 64)
    override val events: Flow<RemoteSessionEvent> = _events.asSharedFlow()

    private val audioPlayer = PcAudioPlayer()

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
    @Volatile
    private var activeNetworkLabel: String = "Wi-Fi"
    @Volatile
    private var useTrueColorDecode: Boolean = false
    @Volatile
    private var lastBitmapConfig: Bitmap.Config = Bitmap.Config.RGB_565

    private val frameCounter = AtomicInteger(0)
    private val bytesReceivedInWindow = AtomicLong(0L)
    private val lastFpsTickMs = AtomicLong(0L)
    private val measuredFps = AtomicInteger(0)
    private val measuredLatencyMs = AtomicInteger(-1)
    private val measuredDecodeMs = AtomicInteger(0)
    @Volatile
    private var measuredBitrateMbps: Float = 0f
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
    private val pendingRelLock = Any()
    private var pendingRelDx = 0f
    private var pendingRelDy = 0f

    // Буфер входящего файла с ПК
    private var dlFileName: String = ""
    private var dlExpectedSize: Long = 0L
    private var dlBuffer: ByteArrayOutputStream? = null

    private val wsClient: OkHttpClient by lazy {
        baseClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private fun detectNetworkLabel(useTls: Boolean): String {
        val ctx = appContext ?: return if (useTls) "WSS" else "Wi-Fi"
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        return when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ->
                if (useTls) "Wi-Fi • WSS" else "Wi-Fi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true ->
                if (useTls) "LAN • WSS" else "Ethernet"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true ->
                if (useTls) "4G/5G • WSS" else "4G/5G"
            else -> if (useTls) "WSS" else "LAN"
        }
    }

    override suspend fun connect(profile: PcProfileEntity) {
        disconnectInternal()
        closedByClient = false
        serverName = profile.name
        frameCounter.set(0)
        bytesReceivedInWindow.set(0L)
        measuredFps.set(0)
        measuredLatencyMs.set(-1)
        measuredDecodeMs.set(0)
        measuredBitrateMbps = 0f
        lastFpsTickMs.set(System.currentTimeMillis())

        val parsed = NetworkValidators.parseEndpoint(profile.ipAddress, profile.port, profile.useTls)
        val cleanHost = parsed.host
        val effectivePort = parsed.port ?: if (parsed.useTls) 443 else profile.port
        val useTls = parsed.useTls || effectivePort == 443
        activeNetworkLabel = detectNetworkLabel(useTls)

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
                    put("fps", profile.targetFps.coerceIn(15, 144))
                    put("auto_quality", quality.isAuto)
                    put("true_color", false)
                }
                ws.send(hello.toString())
                startHeartbeat(ws)
                startFrameDecoder()
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleJsonMessage(text)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                val arr = bytes.toByteArray()
                if (arr.isEmpty()) return
                bytesReceivedInWindow.addAndGet(arr.size.toLong())
                // 0x02 = PCM-пакет звука с ПК, иначе JPEG-кадр видео
                if (arr[0] == 0x02.toByte()) {
                    audioPlayer.playPacket(arr)
                    return
                }
                latestFrameBytes.set(arr)
                frameSignal.trySend(Unit)
                // Немедленный лёгкий ack без блокировки декодера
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
                    val monitorIdx = json.optInt("monitor_idx", 1)
                    val monitorsArr = json.optJSONArray("monitors")
                    val monitors = buildList {
                        if (monitorsArr != null) {
                            for (i in 0 until monitorsArr.length()) {
                                val m = monitorsArr.optJSONObject(i) ?: continue
                                add(
                                    RemoteMonitor(
                                        index = m.optInt("index", i + 1),
                                        name = m.optString("name", "Экран ${i + 1}"),
                                        width = m.optInt("width", 1920),
                                        height = m.optInt("height", 1080)
                                    )
                                )
                            }
                        }
                    }
                    val resArr = json.optJSONArray("resolutions")
                    val resolutions = buildList {
                        if (resArr != null) {
                            for (i in 0 until resArr.length()) {
                                val r = resArr.optJSONObject(i) ?: continue
                                val w = r.optInt("width", 0)
                                val h = r.optInt("height", 0)
                                if (w > 0 && h > 0) {
                                    add(RemoteResolution(w, h, r.optString("label", "$w × $h")))
                                }
                            }
                        }
                    }
                    if (monitors.isNotEmpty() || resolutions.isNotEmpty()) {
                        _events.tryEmit(RemoteSessionEvent.HostCapabilities(monitorIdx, monitors, resolutions))
                    }
                    _state.value = RemoteSessionState.Streaming(
                        frame = currentFrame,
                        remoteWidth = remoteWidth,
                        remoteHeight = remoteHeight,
                        fps = measuredFps.get(),
                        latencyMs = measuredLatencyMs.get(),
                        serverName = serverName,
                        bitrateMbps = measuredBitrateMbps,
                        frameDecodeMs = measuredDecodeMs.get(),
                        lossPercent = 0f,
                        networkLabel = activeNetworkLabel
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
                "clipboard_data" -> {
                    _events.tryEmit(RemoteSessionEvent.ClipboardReceived(json.optString("text", "")))
                }
                "chat_msg" -> {
                    val msgText = json.optString("text", "")
                    if (msgText.isNotBlank()) {
                        _events.tryEmit(
                            RemoteSessionEvent.ChatReceived(
                                ChatMessage(
                                    id = UUID.randomUUID().toString(),
                                    fromPhone = false,
                                    text = msgText,
                                    timestampMs = json.optLong("ts", System.currentTimeMillis())
                                )
                            )
                        )
                    }
                }
                "file_list_data" -> {
                    val arr = json.optJSONArray("files")
                    val files = buildList {
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val f = arr.optJSONObject(i) ?: continue
                                add(
                                    RemoteFileEntry(
                                        name = f.optString("name", ""),
                                        sizeBytes = f.optLong("size", 0L),
                                        modifiedMs = f.optLong("mtime", 0L)
                                    )
                                )
                            }
                        }
                    }
                    _events.tryEmit(
                        RemoteSessionEvent.FileListReceived(
                            files = files,
                            folder = json.optString("folder", "~/Downloads/PulseDeck")
                        )
                    )
                }
                "file_download_start" -> {
                    dlFileName = json.optString("name", "file.bin")
                    dlExpectedSize = json.optLong("size", 0L)
                    dlBuffer = ByteArrayOutputStream()
                    _events.tryEmit(
                        RemoteSessionEvent.FileProgress(
                            FileTransferProgress(dlFileName, isUpload = false, 0L, dlExpectedSize, active = true)
                        )
                    )
                }
                "file_download_chunk" -> {
                    val b64 = json.optString("data", "")
                    val buf = dlBuffer
                    if (b64.isNotEmpty() && buf != null) {
                        val decoded = Base64.decode(b64, Base64.DEFAULT)
                        buf.write(decoded)
                        _events.tryEmit(
                            RemoteSessionEvent.FileProgress(
                                FileTransferProgress(
                                    fileName = dlFileName,
                                    isUpload = false,
                                    transferredBytes = buf.size().toLong(),
                                    totalBytes = dlExpectedSize.coerceAtLeast(buf.size().toLong()),
                                    active = true
                                )
                            )
                        )
                    }
                }
                "file_download_end" -> {
                    val bytes = dlBuffer?.toByteArray()
                    val fname = dlFileName.ifBlank { json.optString("name", "file.bin") }
                    dlBuffer = null
                    _events.tryEmit(
                        RemoteSessionEvent.FileProgress(
                            FileTransferProgress(fname, isUpload = false, bytes?.size?.toLong() ?: 0L, dlExpectedSize, active = false)
                        )
                    )
                    if (bytes != null) {
                        _events.tryEmit(RemoteSessionEvent.FileDownloadReady(fname, bytes))
                    }
                }
                "audio_status" -> {
                    _events.tryEmit(
                        RemoteSessionEvent.AudioStatus(
                            enabled = json.optBoolean("enabled", false),
                            message = json.optString("message", "")
                        )
                    )
                }
                "privacy_status" -> {
                    _events.tryEmit(RemoteSessionEvent.PrivacyStatus(json.optBoolean("enabled", false)))
                }
                "input_lock_status" -> {
                    _events.tryEmit(RemoteSessionEvent.InputLockStatus(json.optBoolean("enabled", false)))
                }
                "system_notice" -> {
                    _events.tryEmit(
                        RemoteSessionEvent.SystemNotice(
                            text = json.optString("text", ""),
                            ok = json.optBoolean("ok", true)
                        )
                    )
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
            val decodeStart = System.nanoTime()
            val desiredConfig = if (useTrueColorDecode) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
            if (desiredConfig != lastBitmapConfig) {
                lastBitmapConfig = desiredConfig
                for (i in bitmapRing.indices) {
                    bitmapRing[i] = null
                }
            }
            val reusable = bitmapRing[bitmapRingIdx]
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = desiredConfig
                inMutable = true
                inDither = false
                if (reusable != null && !reusable.isRecycled && reusable.config == desiredConfig) {
                    inBitmap = reusable
                    inSampleSize = 1
                }
            }
            val bitmap = try {
                BitmapFactory.decodeByteArray(data, 0, data.size, opts)
            } catch (_: IllegalArgumentException) {
                val fallbackOpts = BitmapFactory.Options().apply {
                    inPreferredConfig = desiredConfig
                    inMutable = true
                    inDither = false
                }
                BitmapFactory.decodeByteArray(data, 0, data.size, fallbackOpts)
            } ?: return

            val decodeMs = ((System.nanoTime() - decodeStart) / 1_000_000L).toInt().coerceAtLeast(1)
            measuredDecodeMs.set(decodeMs)

            bitmapRing[bitmapRingIdx] = bitmap
            bitmapRingIdx = (bitmapRingIdx + 1) % bitmapRing.size
            remoteWidth = bitmap.width
            remoteHeight = bitmap.height
            currentFrame = bitmap

            val count = frameCounter.incrementAndGet()
            val now = System.currentTimeMillis()
            val elapsed = now - lastFpsTickMs.get()
            if (elapsed >= 1000L) {
                val sec = elapsed.coerceAtLeast(1L) / 1000f
                val fps = ((count * 1000L) / elapsed.coerceAtLeast(1L)).toInt()
                val bytes = bytesReceivedInWindow.getAndSet(0L)
                measuredBitrateMbps = (bytes * 8f) / (sec * 1_000_000f)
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
                serverName = serverName,
                bitrateMbps = measuredBitrateMbps,
                frameDecodeMs = decodeMs,
                lossPercent = 0f,
                networkLabel = activeNetworkLabel
            )
        } catch (_: OutOfMemoryError) {
            System.gc()
        } catch (_: Exception) {
            // Skip malformed frame cleanly
        }
    }

    fun uploadFile(fileName: String, bytes: ByteArray) {
        val ws = webSocket ?: return
        scope.launch {
            runCatching {
                val total = bytes.size.toLong()
                ws.send(
                    JSONObject().apply {
                        put("type", "file_upload_start")
                        put("name", fileName)
                        put("size", total)
                    }.toString()
                )
                val chunkSize = 48 * 1024
                var offset = 0
                while (offset < bytes.size && !closedByClient) {
                    val end = minOf(offset + chunkSize, bytes.size)
                    val chunk = bytes.copyOfRange(offset, end)
                    val b64 = Base64.encodeToString(chunk, Base64.NO_WRAP)
                    ws.send(
                        JSONObject().apply {
                            put("type", "file_upload_chunk")
                            put("name", fileName)
                            put("data", b64)
                        }.toString()
                    )
                    offset = end
                    _events.tryEmit(
                        RemoteSessionEvent.FileProgress(
                            FileTransferProgress(fileName, isUpload = true, offset.toLong(), total, active = true)
                        )
                    )
                    delay(4)
                }
                ws.send(JSONObject().put("type", "file_upload_end").toString())
                _events.tryEmit(
                    RemoteSessionEvent.FileProgress(
                        FileTransferProgress(fileName, isUpload = true, total, total, active = false)
                    )
                )
            }.onFailure { err ->
                _events.tryEmit(RemoteSessionEvent.SystemNotice("Ошибка отправки: ${err.localizedMessage}", ok = false))
            }
        }
    }

    fun setAudioVolume(volume: Float) {
        audioPlayer.setVolume(volume)
    }

    fun setAudioMuted(muted: Boolean) {
        audioPlayer.setMuted(muted)
    }

    override fun sendInput(event: RemoteInputEvent) {
        val ws = webSocket ?: return
        val payload = JSONObject()
        when (event) {
            is RemoteInputEvent.MouseMoveAbsolute -> {
                val now = System.currentTimeMillis()
                if (now - lastMouseAbsSentMs < 14L) return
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
                    if (now - lastMouseRelSentMs < 12L) return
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
            is RemoteInputEvent.TextUnicode -> {
                payload.put("type", "text_unicode")
                payload.put("value", event.text)
            }
            is RemoteInputEvent.ConfigUpdate -> {
                useTrueColorDecode = event.trueColor
                payload.put("type", "config")
                payload.put("quality", event.jpegQuality)
                payload.put("max_width", event.maxWidth)
                payload.put("fps", event.targetFps.coerceIn(15, 144))
                payload.put("true_color", event.trueColor)
                payload.put("auto_quality", event.autoQuality)
            }
            is RemoteInputEvent.SwitchMonitor -> {
                payload.put("type", "switch_monitor")
                payload.put("index", event.index)
            }
            is RemoteInputEvent.SetResolution -> {
                payload.put("type", "set_resolution")
                payload.put("width", event.width)
                payload.put("height", event.height)
            }
            RemoteInputEvent.RestoreResolution -> {
                payload.put("type", "restore_resolution")
            }
            RemoteInputEvent.RequestClipboard -> {
                payload.put("type", "clipboard_get")
            }
            is RemoteInputEvent.SendClipboard -> {
                payload.put("type", "clipboard_set")
                payload.put("text", event.text)
            }
            is RemoteInputEvent.SendChatMessage -> {
                payload.put("type", "chat_msg")
                payload.put("text", event.text)
                payload.put("ts", System.currentTimeMillis())
            }
            RemoteInputEvent.RequestFileList -> {
                payload.put("type", "file_list")
            }
            is RemoteInputEvent.RequestFileDownload -> {
                payload.put("type", "file_download_request")
                payload.put("name", event.fileName)
            }
            is RemoteInputEvent.ToggleAudio -> {
                payload.put("type", "audio_toggle")
                payload.put("enabled", event.enabled)
            }
            is RemoteInputEvent.TogglePrivacy -> {
                payload.put("type", "privacy_toggle")
                payload.put("enabled", event.enabled)
            }
            is RemoteInputEvent.ToggleInputLock -> {
                payload.put("type", "input_lock_toggle")
                payload.put("enabled", event.enabled)
            }
            is RemoteInputEvent.SystemCommand -> {
                payload.put("type", "system_action")
                payload.put("action", event.action.actionKey)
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
        audioPlayer.release()
        dlBuffer = null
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
