package com.example.data.remote

import android.graphics.Bitmap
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
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Lightweight RFB 3.3 / 3.8 (VNC) client over raw TCP socket.
 * Supports NoAuth & VNC DES authentication, Raw & CopyRect encodings, PointerEvent and KeyEvent.
 */
class VncRfbClient : RemoteClient {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<RemoteSessionState>(RemoteSessionState.Disconnected)
    override val state: StateFlow<RemoteSessionState> = _state.asStateFlow()

    @Volatile
    private var socket: Socket? = null
    @Volatile
    private var output: DataOutputStream? = null
    @Volatile
    private var sessionJob: Job? = null
    @Volatile
    private var writerJob: Job? = null
    @Volatile
    private var closedByClient: Boolean = false

    private val inputQueue = Channel<RemoteInputEvent>(capacity = Channel.UNLIMITED)

    @Volatile
    private var fbWidth: Int = 0
    @Volatile
    private var fbHeight: Int = 0
    @Volatile
    private var pixels: IntArray = IntArray(0)
    @Volatile
    private var pointerX: Int = 0
    @Volatile
    private var pointerY: Int = 0
    @Volatile
    private var buttonMask: Int = 0
    private val latencyMs = AtomicInteger(-1)
    private val frameCount = AtomicInteger(0)
    private val fpsValue = AtomicInteger(0)

    override suspend fun connect(profile: PcProfileEntity) {
        disconnectInternal()
        closedByClient = false
        buttonMask = 0
        frameCount.set(0)
        fpsValue.set(0)
        latencyMs.set(-1)

        _state.value = RemoteSessionState.Connecting("${profile.ipAddress}:${profile.port}")

        sessionJob = scope.launch {
            try {
                val startPing = System.currentTimeMillis()
                val tcp = Socket()
                tcp.tcpNoDelay = true
                tcp.soTimeout = 10_000
                tcp.connect(InetSocketAddress(profile.ipAddress.trim(), profile.port), 5_000)
                latencyMs.set((System.currentTimeMillis() - startPing).toInt().coerceAtLeast(1))
                socket = tcp

                val din = DataInputStream(BufferedInputStream(tcp.getInputStream(), 64 * 1024))
                val dout = DataOutputStream(BufferedOutputStream(tcp.getOutputStream(), 16 * 1024))
                output = dout

                _state.value = RemoteSessionState.Authenticating("VNC (RFB)")

                // 1. ProtocolVersion handshake
                val versionBytes = ByteArray(12)
                din.readFully(versionBytes)
                val serverVersion = String(versionBytes, StandardCharsets.US_ASCII)
                val use38 = serverVersion.startsWith("RFB 003.008") || serverVersion.startsWith("RFB 003.007")
                val clientVersion = if (use38) "RFB 003.008\n" else "RFB 003.003\n"
                dout.write(clientVersion.toByteArray(StandardCharsets.US_ASCII))
                dout.flush()

                // 2. Security handshake
                val selectedSecurity = if (use38) {
                    val numTypes = din.readUnsignedByte()
                    if (numTypes == 0) {
                        val reason = readReasonString(din)
                        throw IllegalStateException("VNC сервер отклонил соединение: $reason")
                    }
                    val types = ByteArray(numTypes)
                    din.readFully(types)
                    val chosen = when {
                        types.contains(1.toByte()) -> 1
                        types.contains(2.toByte()) -> 2
                        else -> throw IllegalStateException("Неподдерживаемый тип авторизации VNC (${types.joinToString()}).")
                    }
                    dout.writeByte(chosen)
                    dout.flush()
                    chosen
                } else {
                    din.readInt()
                }

                when (selectedSecurity) {
                    1 -> {
                        // No auth
                    }
                    2 -> {
                        val challenge = ByteArray(16)
                        din.readFully(challenge)
                        val response = encryptVncChallenge(profile.password, challenge)
                        dout.write(response)
                        dout.flush()
                    }
                    0 -> {
                        val reason = readReasonString(din)
                        throw IllegalStateException("Ошибка авторизации VNC: $reason")
                    }
                    else -> throw IllegalStateException("Неподдерживаемый тип безопасности VNC: $selectedSecurity")
                }

                if (use38 || selectedSecurity == 2) {
                    val authResult = din.readInt()
                    if (authResult != 0) {
                        val reason = if (use38) {
                            runCatching { readReasonString(din) }.getOrDefault("Неверный пароль")
                        } else {
                            "Неверный пароль"
                        }
                        throw IllegalStateException("Авторизация VNC не пройдена: $reason")
                    }
                }

                // 3. ClientInit (shared = 1)
                dout.writeByte(1)
                dout.flush()

                // 4. ServerInit
                fbWidth = din.readUnsignedShort()
                fbHeight = din.readUnsignedShort()
                val pixelFormatBytes = ByteArray(16)
                din.readFully(pixelFormatBytes)
                val nameLen = din.readInt().coerceIn(0, 1024)
                val nameBytes = ByteArray(nameLen)
                din.readFully(nameBytes)
                val serverName = String(nameBytes, StandardCharsets.UTF_8).ifBlank { profile.name }

                // SetPixelFormat: 32bpp, depth 24, little-endian, true-color, RGB888
                dout.writeByte(0) // message-type SetPixelFormat
                dout.writeByte(0); dout.writeByte(0); dout.writeByte(0) // padding
                dout.writeByte(32) // bits-per-pixel
                dout.writeByte(24) // depth
                dout.writeByte(0)  // big-endian-flag = false
                dout.writeByte(1)  // true-color-flag = true
                dout.writeShort(255) // red-max
                dout.writeShort(255) // green-max
                dout.writeShort(255) // blue-max
                dout.writeByte(16) // red-shift
                dout.writeByte(8)  // green-shift
                dout.writeByte(0)  // blue-shift
                dout.writeByte(0); dout.writeByte(0); dout.writeByte(0) // padding

                // SetEncodings: Raw (0) and CopyRect (1)
                dout.writeByte(2) // message-type SetEncodings
                dout.writeByte(0) // padding
                dout.writeShort(2) // count
                dout.writeInt(0) // Raw
                dout.writeInt(1) // CopyRect
                dout.flush()

                pixels = IntArray(fbWidth * fbHeight)
                pointerX = fbWidth / 2
                pointerY = fbHeight / 2

                val initialBitmap = Bitmap.createBitmap(fbWidth.coerceAtLeast(1), fbHeight.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                _state.value = RemoteSessionState.Streaming(
                    frame = initialBitmap,
                    remoteWidth = fbWidth,
                    remoteHeight = fbHeight,
                    fps = 0,
                    latencyMs = latencyMs.get(),
                    serverName = serverName
                )

                startWriterLoop(dout)

                // Request first full frame
                sendFramebufferUpdateRequest(dout, incremental = false)
                var lastFpsTime = System.currentTimeMillis()
                var lastRequestTime = System.currentTimeMillis()
                tcp.soTimeout = 15_000

                while (isActive && !closedByClient && !tcp.isClosed) {
                    val msgType = din.readUnsignedByte()
                    when (msgType) {
                        0 -> { // FramebufferUpdate
                            din.readUnsignedByte() // padding
                            val numRects = din.readUnsignedShort()
                            val rectBuf = ByteArray(4)
                            for (i in 0 until numRects) {
                                val rx = din.readUnsignedShort()
                                val ry = din.readUnsignedShort()
                                val rw = din.readUnsignedShort()
                                val rh = din.readUnsignedShort()
                                val encoding = din.readInt()
                                when (encoding) {
                                    0 -> decodeRawRect(din, rx, ry, rw, rh, rectBuf)
                                    1 -> {
                                        val srcX = din.readUnsignedShort()
                                        val srcY = din.readUnsignedShort()
                                        decodeCopyRect(srcX, srcY, rx, ry, rw, rh)
                                    }
                                    else -> {
                                        // Unsupported encoding requested? Shouldn't happen since we sent Raw+CopyRect
                                        throw IllegalStateException("Сервер отправил неподдерживаемую кодировку VNC: $encoding")
                                    }
                                }
                            }

                            val bitmap = Bitmap.createBitmap(fbWidth, fbHeight, Bitmap.Config.ARGB_8888)
                            bitmap.setPixels(pixels, 0, fbWidth, 0, 0, fbWidth, fbHeight)

                            val now = System.currentTimeMillis()
                            val cnt = frameCount.incrementAndGet()
                            val dt = now - lastFpsTime
                            if (dt >= 1000L) {
                                fpsValue.set(((cnt * 1000L) / dt.coerceAtLeast(1L)).toInt())
                                frameCount.set(0)
                                lastFpsTime = now
                            }

                            _state.value = RemoteSessionState.Streaming(
                                frame = bitmap,
                                remoteWidth = fbWidth,
                                remoteHeight = fbHeight,
                                fps = fpsValue.get(),
                                latencyMs = latencyMs.get(),
                                serverName = serverName
                            )

                            val frameDelay = (1000L / profile.targetFps.coerceIn(10, 60)) - (now - lastRequestTime)
                            if (frameDelay > 2L) delay(frameDelay)
                            lastRequestTime = System.currentTimeMillis()
                            sendFramebufferUpdateRequest(dout, incremental = true)
                        }
                        1 -> { // SetColourMapEntries (skip)
                            din.readUnsignedByte()
                            din.readUnsignedShort()
                            val n = din.readUnsignedShort()
                            din.skipBytes(n * 6)
                        }
                        2 -> { /* Bell */ }
                        3 -> { // ServerCutText (skip)
                            din.skipBytes(3)
                            val len = din.readInt()
                            if (len > 0) din.skipBytes(len)
                        }
                        else -> {
                            // Ignore unknown server message safely
                        }
                    }
                }
            } catch (e: Exception) {
                if (!closedByClient) {
                    _state.value = RemoteSessionState.Error(
                        title = "Ошибка VNC-подключения",
                        message = e.localizedMessage ?: "Не удалось подключиться к VNC-серверу ${profile.ipAddress}:${profile.port}."
                    )
                }
            } finally {
                disconnectInternal()
            }
        }
    }

    private fun startWriterLoop(dout: DataOutputStream) {
        writerJob?.cancel()
        writerJob = scope.launch {
            for (event in inputQueue) {
                if (closedByClient) break
                runCatching {
                    writeInputEvent(dout, event)
                    dout.flush()
                }
            }
        }
    }

    private fun writeInputEvent(dout: DataOutputStream, event: RemoteInputEvent) {
        when (event) {
            is RemoteInputEvent.MouseMoveAbsolute -> {
                pointerX = (event.normX * fbWidth).toInt().coerceIn(0, (fbWidth - 1).coerceAtLeast(0))
                pointerY = (event.normY * fbHeight).toInt().coerceIn(0, (fbHeight - 1).coerceAtLeast(0))
                sendPointer(dout, pointerX, pointerY, buttonMask)
            }
            is RemoteInputEvent.MouseMoveRelative -> {
                pointerX = (pointerX + event.dx.toInt()).coerceIn(0, (fbWidth - 1).coerceAtLeast(0))
                pointerY = (pointerY + event.dy.toInt()).coerceIn(0, (fbHeight - 1).coerceAtLeast(0))
                sendPointer(dout, pointerX, pointerY, buttonMask)
            }
            is RemoteInputEvent.MouseButtonState -> {
                buttonMask = if (event.pressed) {
                    buttonMask or event.button.vncMask
                } else {
                    buttonMask and event.button.vncMask.inv()
                }
                sendPointer(dout, pointerX, pointerY, buttonMask)
            }
            is RemoteInputEvent.MouseClick -> {
                sendPointer(dout, pointerX, pointerY, buttonMask or event.button.vncMask)
                sendPointer(dout, pointerX, pointerY, buttonMask)
            }
            is RemoteInputEvent.MouseScroll -> {
                val mask = if (event.deltaY > 0f) 8 else 16
                sendPointer(dout, pointerX, pointerY, buttonMask or mask)
                sendPointer(dout, pointerX, pointerY, buttonMask)
            }
            is RemoteInputEvent.KeyState -> {
                val keysym = keyNameToKeysym(event.key) ?: return
                sendKey(dout, keysym, event.pressed)
            }
            is RemoteInputEvent.GamepadButtonState -> {
                val keysym = gamepadButtonToKeysym(event.button) ?: return
                sendKey(dout, keysym, event.pressed)
            }
            is RemoteInputEvent.ShortcutCombo -> {
                for (ks in event.shortcut.vncKeysyms) {
                    sendKey(dout, ks, true)
                }
                for (ks in event.shortcut.vncKeysyms.reversed()) {
                    sendKey(dout, ks, false)
                }
            }
            is RemoteInputEvent.TextInput -> {
                for (ch in event.text) {
                    val code = ch.code
                    sendKey(dout, code, true)
                    sendKey(dout, code, false)
                }
            }
            RemoteInputEvent.ResetAll -> {
                buttonMask = 0
                sendPointer(dout, pointerX, pointerY, 0)
            }
            else -> {
                // Sticks/triggers/dynamic config aren't natively part of raw RFB 3.8
            }
        }
    }

    private fun keyNameToKeysym(name: String): Int? = when (name.lowercase().trim()) {
        "space" -> 0x0020
        "enter", "return" -> 0xFF0D
        "esc", "escape" -> 0xFF1B
        "tab" -> 0xFF09
        "shift" -> 0xFFE1
        "ctrl", "control" -> 0xFFE3
        "alt" -> 0xFFE9
        "win", "meta" -> 0xFFEB
        "backspace" -> 0xFF08
        "delete", "del" -> 0xFFFF
        "up", "arrowup" -> 0xFF52
        "down", "arrowdown" -> 0xFF54
        "left", "arrowleft" -> 0xFF51
        "right", "arrowright" -> 0xFF53
        else -> {
            val clean = name.trim()
            if (clean.length == 1) clean[0].lowercaseChar().code else null
        }
    }

    private fun gamepadButtonToKeysym(button: GamepadButton): Int? = when (button) {
        GamepadButton.A -> 0x0020 // Space
        GamepadButton.B -> 0xFF1B // Escape
        GamepadButton.X -> 0x0065 // e
        GamepadButton.Y -> 0x0072 // r
        GamepadButton.DPAD_UP -> 0xFF52
        GamepadButton.DPAD_DOWN -> 0xFF54
        GamepadButton.DPAD_LEFT -> 0xFF51
        GamepadButton.DPAD_RIGHT -> 0xFF53
        GamepadButton.START -> 0xFF0D // Enter
        GamepadButton.SELECT -> 0xFF09 // Tab
        GamepadButton.LB -> 0x0071 // q
        GamepadButton.RB -> 0x0066 // f
        GamepadButton.LT -> 0xFFE1 // Shift_L
        GamepadButton.RT -> 0xFFE3 // Control_L
        else -> null
    }

    private fun sendPointer(dout: DataOutputStream, x: Int, y: Int, mask: Int) {
        dout.writeByte(5) // PointerEvent
        dout.writeByte(mask)
        dout.writeShort(x)
        dout.writeShort(y)
    }

    private fun sendKey(dout: DataOutputStream, keysym: Int, pressed: Boolean) {
        dout.writeByte(4) // KeyEvent
        dout.writeByte(if (pressed) 1 else 0)
        dout.writeShort(0)
        dout.writeInt(keysym)
    }

    private fun sendFramebufferUpdateRequest(dout: DataOutputStream, incremental: Boolean) {
        synchronized(dout) {
            dout.writeByte(3)
            dout.writeByte(if (incremental) 1 else 0)
            dout.writeShort(0)
            dout.writeShort(0)
            dout.writeShort(fbWidth)
            dout.writeShort(fbHeight)
            dout.flush()
        }
    }

    private fun decodeRawRect(din: DataInputStream, rx: Int, ry: Int, rw: Int, rh: Int, buf: ByteArray) {
        val rowBytes = ByteArray(rw * 4)
        for (row in 0 until rh) {
            din.readFully(rowBytes)
            val dstY = ry + row
            if (dstY !in 0 until fbHeight) continue
            val rowOffset = dstY * fbWidth
            for (col in 0 until rw) {
                val dstX = rx + col
                if (dstX !in 0 until fbWidth) continue
                val p = col * 4
                val b = rowBytes[p].toInt() and 0xFF
                val g = rowBytes[p + 1].toInt() and 0xFF
                val r = rowBytes[p + 2].toInt() and 0xFF
                pixels[rowOffset + dstX] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private fun decodeCopyRect(srcX: Int, srcY: Int, rx: Int, ry: Int, rw: Int, rh: Int) {
        val copy = IntArray(rw * rh)
        for (row in 0 until rh) {
            val sy = srcY + row
            if (sy !in 0 until fbHeight) continue
            for (col in 0 until rw) {
                val sx = srcX + col
                if (sx in 0 until fbWidth) {
                    copy[row * rw + col] = pixels[sy * fbWidth + sx]
                }
            }
        }
        for (row in 0 until rh) {
            val dy = ry + row
            if (dy !in 0 until fbHeight) continue
            for (col in 0 until rw) {
                val dx = rx + col
                if (dx in 0 until fbWidth) {
                    pixels[dy * fbWidth + dx] = copy[row * rw + col]
                }
            }
        }
    }

    private fun readReasonString(din: DataInputStream): String {
        val len = din.readInt().coerceIn(0, 1024)
        val bytes = ByteArray(len)
        din.readFully(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }

    private fun encryptVncChallenge(password: String, challenge: ByteArray): ByteArray {
        val keyBytes = ByteArray(8)
        val pwdBytes = password.toByteArray(StandardCharsets.ISO_8859_1)
        for (i in 0 until minOf(8, pwdBytes.size)) {
            keyBytes[i] = reverseBits(pwdBytes[i])
        }
        val secretKey = SecretKeySpec(keyBytes, "DES")
        val cipher = Cipher.getInstance("DES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        return cipher.doFinal(challenge)
    }

    private fun reverseBits(b: Byte): Byte {
        var v = b.toInt() and 0xFF
        var r = 0
        repeat(8) {
            r = (r shl 1) or (v and 1)
            v = v ushr 1
        }
        return r.toByte()
    }

    override fun sendInput(event: RemoteInputEvent) {
        inputQueue.trySend(event)
    }

    override fun disconnect(reason: String) {
        closedByClient = true
        disconnectInternal()
        _state.value = RemoteSessionState.Disconnected
    }

    private fun disconnectInternal() {
        writerJob?.cancel()
        writerJob = null
        sessionJob?.cancel()
        sessionJob = null
        runCatching { output?.close() }
        runCatching { socket?.close() }
        output = null
        socket = null
    }

    fun release() {
        disconnect()
        scope.cancel()
    }
}
