package com.example.data.remote

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import java.util.ArrayDeque

/**
 * Hardware low-latency H.264 decoder (MediaCodec -> Surface).
 * Keeps zero output buffering and waits for an IDR keyframe after attach or loss
 * so video starts cleanly without corruption or latency buildup.
 */
class H264MediaCodecDecoder(
    private val onFrameRendered: (decodeMs: Int, encMs: Int, width: Int, height: Int) -> Unit,
    private val onRequestIdr: () -> Unit,
    private val onDecoderFailed: (String) -> Unit
) {
    private val lock = Any()
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    private var configuredWidth: Int = 1280
    private var configuredHeight: Int = 720
    private var awaitingKeyframe: Boolean = true
    private var failureCount: Int = 0
    private var hasRenderedFrame: Boolean = false
    private val bufferInfo = MediaCodec.BufferInfo()
    private val pendingMeta = ArrayDeque<Pair<Long, Int>>() // (submitNanoTime, encMs)

    @Volatile
    var isConfigured: Boolean = false
        private set

    fun setSurface(newSurface: Surface?) {
        synchronized(lock) {
            if (surface === newSurface) return
            surface = newSurface
            releaseCodecUnlocked()
            if (newSurface != null && newSurface.isValid) {
                tryConfigureUnlocked(configuredWidth, configuredHeight)
                awaitingKeyframe = true
                onRequestIdr()
            }
        }
    }

    fun hasValidSurface(): Boolean = synchronized(lock) { surface?.isValid == true }

    fun updateExpectedSize(width: Int, height: Int) {
        val ew = width.coerceIn(320, 3840)
        val eh = height.coerceIn(180, 2160)
        synchronized(lock) {
            if (ew != configuredWidth || eh != configuredHeight) {
                configuredWidth = ew
                configuredHeight = eh
                if (surface?.isValid == true && !isConfigured) {
                    tryConfigureUnlocked(ew, eh)
                }
            }
        }
    }

    fun markAwaitingKeyframe() {
        synchronized(lock) {
            awaitingKeyframe = true
        }
    }

    private fun tryConfigureUnlocked(width: Int, height: Int): Boolean {
        val targetSurface = surface ?: return false
        if (!targetSurface.isValid) return false
        releaseCodecUnlocked()
        return try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2 * 1024 * 1024)
                runCatching { setInteger(MediaFormat.KEY_PRIORITY, 0) }
                runCatching { setInteger(MediaFormat.KEY_OPERATING_RATE, 120) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching { setInteger(MediaFormat.KEY_LOW_LATENCY, 1) }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    runCatching { setInteger(MediaFormat.KEY_ALLOW_FRAME_DROP, 1) }
                }
                // Vendor low-latency hints (ignored harmlessly where unsupported)
                runCatching { setInteger("vendor.qti-ext-dec-low-latency.enable", 1) }
                runCatching { setInteger("vendor.rtc-ext-dec-low-latency.enable", 1) }
            }
            val dec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            dec.configure(format, targetSurface, null, 0)
            dec.start()
            codec = dec
            isConfigured = true
            awaitingKeyframe = true
            failureCount = 0
            pendingMeta.clear()
            true
        } catch (t: Throwable) {
            releaseCodecUnlocked()
            failureCount++
            if (failureCount >= 3) {
                onDecoderFailed(t.localizedMessage ?: "MediaCodec init failed")
            }
            false
        }
    }

    fun submitFrame(data: ByteArray, isKeyframe: Boolean, encMs: Int) {
        if (data.isEmpty()) return
        synchronized(lock) {
            val targetSurface = surface
            if (targetSurface == null || !targetSurface.isValid) {
                awaitingKeyframe = true
                return
            }
            if (!isConfigured || codec == null) {
                if (!tryConfigureUnlocked(configuredWidth, configuredHeight)) return
            }
            if (awaitingKeyframe) {
                if (!isKeyframe && !containsSps(data)) {
                    return
                }
                awaitingKeyframe = false
            }

            val dec = codec ?: return
            try {
                val inputIndex = dec.dequeueInputBuffer(8_000L)
                if (inputIndex >= 0) {
                    val buf = dec.getInputBuffer(inputIndex)
                    if (buf != null) {
                        buf.clear()
                        if (data.size <= buf.capacity()) {
                            buf.put(data)
                            val flags = if (isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            val ptsUs = System.nanoTime() / 1_000L
                            dec.queueInputBuffer(inputIndex, 0, data.size, ptsUs, flags)
                            if (pendingMeta.size > 8) pendingMeta.pollFirst()
                            pendingMeta.addLast(System.nanoTime() to encMs)
                        } else {
                            dec.queueInputBuffer(inputIndex, 0, 0, 0L, 0)
                            awaitingKeyframe = true
                            onRequestIdr()
                        }
                    }
                } else {
                    // Input queue saturated — drop & request fresh IDR instead of building latency
                    drainUnlocked(dec)
                    if (!isKeyframe) {
                        awaitingKeyframe = true
                        onRequestIdr()
                    }
                    return
                }
                drainUnlocked(dec)
                failureCount = 0
            } catch (t: Throwable) {
                failureCount++
                releaseCodecUnlocked()
                awaitingKeyframe = true
                if (failureCount >= 3) {
                    onDecoderFailed(t.localizedMessage ?: "MediaCodec runtime error")
                } else {
                    onRequestIdr()
                }
            }
        }
    }

    private fun drainUnlocked(dec: MediaCodec) {
        var safety = 0
        while (safety++ < 6) {
            val outIndex = dec.dequeueOutputBuffer(bufferInfo, 0L)
            when {
                outIndex >= 0 -> {
                    val meta = pendingMeta.pollFirst()
                    val decodeMs = if (meta != null) {
                        ((System.nanoTime() - meta.first) / 1_000_000L).toInt().coerceIn(1, 500)
                    } else 1
                    val encMs = meta?.second ?: 0
                    dec.releaseOutputBuffer(outIndex, true)
                    hasRenderedFrame = true
                    onFrameRendered(decodeMs, encMs, configuredWidth, configuredHeight)
                }
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val fmt = dec.outputFormat
                    val w = if (fmt.containsKey(MediaFormat.KEY_WIDTH)) fmt.getInteger(MediaFormat.KEY_WIDTH) else configuredWidth
                    val h = if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) fmt.getInteger(MediaFormat.KEY_HEIGHT) else configuredHeight
                    if (w > 0 && h > 0) {
                        configuredWidth = w
                        configuredHeight = h
                    }
                }
                else -> break
            }
        }
    }

    private fun containsSps(data: ByteArray): Boolean {
        var i = 0
        val n = data.size
        while (i < n - 4) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) {
                if (data[i + 2].toInt() == 1 && (data[i + 3].toInt() and 0x1F) == 7) return true
                if (i < n - 5 && data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1 && (data[i + 4].toInt() and 0x1F) == 7) return true
            }
            i++
        }
        return false
    }

    private fun releaseCodecUnlocked() {
        isConfigured = false
        pendingMeta.clear()
        val dec = codec
        codec = null
        if (dec != null) {
            runCatching { dec.stop() }
            runCatching { dec.release() }
        }
    }

    fun release() {
        synchronized(lock) {
            surface = null
            releaseCodecUnlocked()
            hasRenderedFrame = false
        }
    }
}
