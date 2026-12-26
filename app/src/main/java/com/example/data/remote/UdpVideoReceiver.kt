package com.example.data.remote

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Direct UDP video receiver for Wi-Fi / LAN / Tailscale.
 * Assembles MTU-safe 22-byte header fragments, aggressively drops incomplete old frames,
 * tracks loss percentage, and falls back gracefully if UDP is blocked.
 */
class UdpVideoReceiver(
    private val host: String,
    private val port: Int,
    private val token: Int,
    private val onFrame: (data: ByteArray, isH264: Boolean, isKeyframe: Boolean, encMs: Int) -> Unit,
    private val onUdpActive: () -> Unit,
    private val onUdpTimeout: () -> Unit,
    private val onFrameDropped: (isH264: Boolean) -> Unit
) {
    private val running = AtomicBoolean(false)
    private val acked = AtomicBoolean(false)
    private val totalExpectedFrames = AtomicLong(0L)
    private val totalDroppedFrames = AtomicLong(0L)
    private val bytesWindow = AtomicLong(0L)
    private val windowExpected = AtomicInteger(0)
    private val windowDropped = AtomicInteger(0)

    @Volatile
    private var socket: DatagramSocket? = null
    @Volatile
    private var targetAddress: InetAddress? = null
    private var recvThread: Thread? = null
    private var keepaliveThread: Thread? = null
    private var inputExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "PulseDeck-UdpInput").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
        }
    }

    val isAcked: Boolean get() = running.get() && acked.get()

    /**
     * Sends raw gaming input over UDP (magic "PDI1" + uint32 LE token + UTF-8 JSON).
     * Dispatches on a dedicated ordered background thread to stay non-blocking on UI threads.
     */
    fun sendInputPacket(jsonBytes: ByteArray): Boolean {
        val sock = socket ?: return false
        val addr = targetAddress ?: return false
        if (!running.get() || !acked.get()) return false
        if (jsonBytes.size > 1400) return false
        val pktBytes = ByteBuffer.allocate(8 + jsonBytes.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(INPUT_MAGIC)
            putInt(token)
            put(jsonBytes)
        }.array()
        val packet = DatagramPacket(pktBytes, pktBytes.size, addr, port)
        return try {
            inputExecutor.execute {
                runCatching { sock.send(packet) }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun start() {
        if (running.getAndSet(true)) return
        acked.set(false)
        recvThread = Thread({ runReceiver() }, "PulseDeck-UdpRecv").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun consumeStats(): Pair<Float, Long> {
        val exp = windowExpected.getAndSet(0)
        val drp = windowDropped.getAndSet(0)
        val bytes = bytesWindow.getAndSet(0L)
        val lossPct = if (exp > 0) ((drp * 100f) / exp).coerceIn(0f, 100f) else 0f
        return lossPct to bytes
    }

    private fun runReceiver() {
        try {
            val targetAddr = InetAddress.getByName(host)
            targetAddress = targetAddr
            val sock = DatagramSocket().apply {
                receiveBufferSize = 512 * 1024
                sendBufferSize = 128 * 1024
                soTimeout = 400
            }
            socket = sock

            val helloBytes = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("PDV1_HELLO".toByteArray(Charsets.US_ASCII))
                putInt(token)
            }.array()
            val helloPacket = DatagramPacket(helloBytes, helloBytes.size, targetAddr, port)

            // Send initial handshake burst & periodic keepalive
            keepaliveThread = Thread({
                var elapsedMs = 0L
                while (running.get()) {
                    runCatching { sock.send(helloPacket) }
                    val waitMs = if (acked.get()) 2500L else 400L
                    try {
                        Thread.sleep(waitMs)
                    } catch (_: InterruptedException) {
                        break
                    }
                    elapsedMs += waitMs
                    if (!acked.get() && elapsedMs >= 2400L && running.get()) {
                        onUdpTimeout()
                        break
                    }
                }
            }, "PulseDeck-UdpHello").apply {
                isDaemon = true
                start()
            }

            val recvBuf = ByteArray(1600)
            val packet = DatagramPacket(recvBuf, recvBuf.size)
            val assemblyBuf = ByteArray(512 * 1024)
            var chunkSeen = BooleanArray(512)
            val fixedStride = 1180

            // Single active frame assembler (always prefer latest frame, drop older incomplete ones)
            var currentFrameId = -1L
            var currentIsH264 = true
            var currentIsKey = false
            var currentEncMs = 0
            var expectedChunks = 0
            var receivedChunks = 0
            var assembledMaxEnd = 0
            var useFastBuf = true
            var fallbackChunks: Array<ByteArray?> = emptyArray()

            while (running.get()) {
                try {
                    sock.receive(packet)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    if (running.get()) break else return
                }

                val len = packet.length
                if (len < 12) continue

                // Check PDV1_ACK (8 + 4 bytes)
                if (len >= 12 &&
                    recvBuf[0] == 'P'.code.toByte() &&
                    recvBuf[1] == 'D'.code.toByte() &&
                    recvBuf[2] == 'V'.code.toByte() &&
                    recvBuf[3] == '1'.code.toByte() &&
                    recvBuf[4] == '_'.code.toByte() &&
                    recvBuf[5] == 'A'.code.toByte()
                ) {
                    val ackTok = ByteBuffer.wrap(recvBuf, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    if (ackTok == token && !acked.getAndSet(true)) {
                        onUdpActive()
                    }
                    continue
                }

                if (len < HEADER_SIZE) continue
                if (recvBuf[0] != 'P'.code.toByte() ||
                    recvBuf[1] != 'D'.code.toByte() ||
                    recvBuf[2] != 'V'.code.toByte() ||
                    recvBuf[3] != '1'.code.toByte()
                ) continue

                val bb = ByteBuffer.wrap(recvBuf, 4, HEADER_SIZE - 4).order(ByteOrder.LITTLE_ENDIAN)
                val pktToken = bb.int
                if (pktToken != token) continue

                if (!acked.getAndSet(true)) {
                    onUdpActive()
                }

                val frameId = bb.int.toLong() and 0xFFFFFFFFL
                val chunkIdx = bb.short.toInt() and 0xFFFF
                val chunkCount = bb.short.toInt() and 0xFFFF
                @Suppress("UNUSED_VARIABLE")
                val sendTsMs = bb.int.toLong() and 0xFFFFFFFFL
                val flags = bb.get().toInt() and 0xFF
                val encMs = bb.get().toInt() and 0xFF

                if (chunkCount <= 0 || chunkIdx >= chunkCount) continue
                bytesWindow.addAndGet(len.toLong())

                val isKey = (flags and FLAG_KEYFRAME) != 0
                val isH264 = (flags and FLAG_H264) != 0

                if (currentFrameId != -1L && frameId < currentFrameId) {
                    // Stale packet from an already-superseded frame
                    continue
                }

                if (frameId != currentFrameId) {
                    if (currentFrameId != -1L && receivedChunks < expectedChunks) {
                        totalDroppedFrames.incrementAndGet()
                        windowDropped.incrementAndGet()
                        onFrameDropped(currentIsH264)
                    }
                    if (currentFrameId != -1L && frameId > currentFrameId + 1L) {
                        val gap = (frameId - currentFrameId - 1L).coerceAtMost(50L).toInt()
                        windowExpected.addAndGet(gap)
                        windowDropped.addAndGet(gap)
                        totalExpectedFrames.addAndGet(gap.toLong())
                        totalDroppedFrames.addAndGet(gap.toLong())
                        onFrameDropped(isH264)
                    }
                    totalExpectedFrames.incrementAndGet()
                    windowExpected.incrementAndGet()
                    currentFrameId = frameId
                    currentIsH264 = isH264
                    currentIsKey = isKey
                    currentEncMs = encMs
                    expectedChunks = chunkCount
                    receivedChunks = 0
                    assembledMaxEnd = 0
                    if (chunkCount * fixedStride <= assemblyBuf.size) {
                        useFastBuf = true
                        if (chunkSeen.size < chunkCount) {
                            chunkSeen = BooleanArray(chunkCount)
                        }
                        java.util.Arrays.fill(chunkSeen, 0, chunkCount, false)
                        fallbackChunks = emptyArray()
                    } else {
                        useFastBuf = false
                        fallbackChunks = arrayOfNulls(chunkCount)
                    }
                }

                val payloadLen = len - HEADER_SIZE
                if (useFastBuf) {
                    val destOffset = chunkIdx * fixedStride
                    val expectedStrideMatch = (chunkIdx == chunkCount - 1 && payloadLen <= fixedStride) ||
                        (chunkIdx < chunkCount - 1 && payloadLen == fixedStride)
                    if (expectedStrideMatch && destOffset + payloadLen <= assemblyBuf.size) {
                        if (!chunkSeen[chunkIdx]) {
                            System.arraycopy(recvBuf, HEADER_SIZE, assemblyBuf, destOffset, payloadLen)
                            chunkSeen[chunkIdx] = true
                            val end = destOffset + payloadLen
                            if (end > assembledMaxEnd) assembledMaxEnd = end
                            receivedChunks++
                        }
                    } else {
                        // Unexpected stride — seamlessly switch current frame to dynamic fallback
                        useFastBuf = false
                        fallbackChunks = arrayOfNulls(expectedChunks)
                        for (i in 0 until expectedChunks) {
                            if (chunkSeen[i]) {
                                val off = i * fixedStride
                                val partLen = if (i == expectedChunks - 1) {
                                    (assembledMaxEnd - off).coerceAtLeast(0)
                                } else fixedStride
                                val copy = ByteArray(partLen)
                                System.arraycopy(assemblyBuf, off, copy, 0, partLen)
                                fallbackChunks[i] = copy
                            }
                        }
                        if (fallbackChunks.getOrNull(chunkIdx) == null) {
                            val copy = ByteArray(payloadLen)
                            System.arraycopy(recvBuf, HEADER_SIZE, copy, 0, payloadLen)
                            fallbackChunks[chunkIdx] = copy
                            receivedChunks++
                        }
                    }
                } else if (fallbackChunks.getOrNull(chunkIdx) == null) {
                    val copy = ByteArray(payloadLen)
                    System.arraycopy(recvBuf, HEADER_SIZE, copy, 0, payloadLen)
                    fallbackChunks[chunkIdx] = copy
                    receivedChunks++
                }

                if (receivedChunks == expectedChunks) {
                    val full = if (useFastBuf) {
                        val out = ByteArray(assembledMaxEnd)
                        System.arraycopy(assemblyBuf, 0, out, 0, assembledMaxEnd)
                        out
                    } else {
                        var totalSize = 0
                        for (part in fallbackChunks) {
                            totalSize += part?.size ?: 0
                        }
                        val out = ByteArray(totalSize)
                        var offset = 0
                        for (part in fallbackChunks) {
                            if (part != null) {
                                System.arraycopy(part, 0, out, offset, part.size)
                                offset += part.size
                            }
                        }
                        out
                    }
                    currentFrameId = -1L
                    expectedChunks = 0
                    receivedChunks = 0
                    assembledMaxEnd = 0
                    fallbackChunks = emptyArray()
                    onFrame(full, isH264, isKey, encMs)
                }
            }
        } catch (_: Throwable) {
            if (running.get() && !acked.get()) {
                onUdpTimeout()
            }
        } finally {
            closeSocket()
        }
    }

    private fun closeSocket() {
        val s = socket
        socket = null
        runCatching { s?.close() }
    }

    fun stop() {
        running.set(false)
        keepaliveThread?.interrupt()
        keepaliveThread = null
        closeSocket()
        targetAddress = null
        inputExecutor.shutdownNow()
        recvThread = null
    }

    companion object {
        private const val HEADER_SIZE = 22
        private const val FLAG_KEYFRAME = 0x01
        private const val FLAG_H264 = 0x02
        private val INPUT_MAGIC = "PDI1".toByteArray(Charsets.US_ASCII)
    }
}
