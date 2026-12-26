package com.example.data.remote

import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import java.util.ArrayDeque

/**
 * Hardware low-latency H.264 decoder (MediaCodec -> SurfaceView).
 * Prefers real hardware decoders, falls back cleanly if a budget SoC rejects vendor flags,
 * drops stale queued output frames, and waits for IDR after attach or loss.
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
    private var cachedHwDecoderName: String? = null
    private var hwLookupDone: Boolean = false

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

    private fun findHardwareAvcDecoderName(): String? {
        if (hwLookupDone) return cachedHwDecoderName
        hwLookupDone = true
        cachedHwDecoderName = runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            var fallbackHw: String? = null
            for (info in list.codecInfos) {
                if (info.isEncoder) continue
                val supportsAvc = info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }
                if (!supportsAvc) continue
                val name = info.name
                val lower = name.lowercase()
                val isSoftware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    info.isSoftwareOnly
                } else {
                    lower.startsWith("omx.google.") || lower.startsWith("c2.android.") || lower.contains(".sw.")
                }
                if (isSoftware) continue
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isHardwareAccelerated) {
                    return@runCatching name
                }
                if (fallbackHw == null) fallbackHw = name
            }
            fallbackHw
        }.getOrNull()
        return cachedHwDecoderName
    }

    private fun buildFormat(width: Int, height: Int, aggressiveLowLatency: Boolean): MediaFormat {
        return MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2 * 1024 * 1024)
            runCatching { setInteger(MediaFormat.KEY_PRIORITY, 0) }
            if (aggressiveLowLatency) {
                // Request 60/90 operating rate cautiously — some budget SoCs reject 120
                runCatching { setInteger(MediaFormat.KEY_OPERATING_RATE, 60) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching { setInteger(MediaFormat.KEY_LOW_LATENCY, 1) }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    runCatching { setInteger(MediaFormat.KEY_ALLOW_FRAME_DROP, 1) }
                }
                // Vendor low-latency hints (Qualcomm + MediaTek + RTC; safely ignored if unsupported)
                runCatching { setInteger("vendor.qti-ext-dec-low-latency.enable", 1) }
                runCatching { setInteger("vendor.rtc-ext-dec-low-latency.enable", 1) }
                runCatching { setInteger("vendor.mtk.low-latency", 1) }
                runCatching { setInteger("vdec-lowlatency", 1) }
            }
        }
    }

    private fun tryStartWith(targetSurface: Surface, width: Int, height: Int, aggressive: Boolean): MediaCodec? {
        val hwName = findHardwareAvcDecoderName()
        var dec: MediaCodec? = null
        return try {
            dec = if (hwName != null) {
                runCatching { MediaCodec.createByCodecName(hwName) }
                    .getOrElse { MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC) }
            } else {
                MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            }
            dec.configure(buildFormat(width, height, aggressive), targetSurface, null, 0)
            dec.start()
            dec
        } catch (_: Throwable) {
            runCatching { dec?.stop() }
            runCatching { dec?.release() }
            null
        }
    }

    private fun tryConfigureUnlocked(width: Int, height: Int): Boolean {
        val targetSurface = surface ?: return false
        if (!targetSurface.isValid) return false
        releaseCodecUnlocked()
        // Try low-latency config first; on budget SoCs that reject vendor keys, fall back to clean HW config
        val started = tryStartWith(targetSurface, width, height, aggressive = true)
            ?: tryStartWith(targetSurface, width, height, aggressive = false)
        if (started != null) {
            codec = started
            isConfigured = true
            awaitingKeyframe = true
            failureCount = 0
            pendingMeta.clear()
            return true
        }
        failureCount++
        if (failureCount >= 3) {
            onDecoderFailed("MediaCodec init failed")
        }
        return false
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
                // Drain finished output frames BEFORE dequeuing input so budget decoders never stall
                drainUnlocked(dec)

                var inputIndex = dec.dequeueInputBuffer(0L)
                if (inputIndex < 0) {
                    inputIndex = dec.dequeueInputBuffer(2_000L)
                }
                if (inputIndex >= 0) {
                    val buf = dec.getInputBuffer(inputIndex)
                    if (buf != null) {
                        buf.clear()
                        if (data.size <= buf.capacity()) {
                            buf.put(data)
                            val flags = if (isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            val ptsUs = System.nanoTime() / 1_000L
                            dec.queueInputBuffer(inputIndex, 0, data.size, ptsUs, flags)
                            if (pendingMeta.size > 6) pendingMeta.pollFirst()
                            pendingMeta.addLast(System.nanoTime() to encMs)
                        } else {
                            dec.queueInputBuffer(inputIndex, 0, 0, 0L, 0)
                            awaitingKeyframe = true
                            onRequestIdr()
                        }
                    }
                } else {
                    // Input queue saturated — drop & request fresh IDR instead of building latency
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
        var lastReadyIndex = -1
        while (safety++ < 8) {
            val outIndex = dec.dequeueOutputBuffer(bufferInfo, 0L)
            when {
                outIndex >= 0 -> {
                    // If multiple frames are queued on a budget decoder, skip stale ones and render only the latest
                    if (lastReadyIndex >= 0) {
                        dec.releaseOutputBuffer(lastReadyIndex, false)
                        pendingMeta.pollFirst()
                    }
                    lastReadyIndex = outIndex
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
        if (lastReadyIndex >= 0) {
            val meta = pendingMeta.pollFirst()
            val decodeMs = if (meta != null) {
                ((System.nanoTime() - meta.first) / 1_000_000L).toInt().coerceIn(1, 500)
            } else 1
            val encMs = meta?.second ?: 0
            dec.releaseOutputBuffer(lastReadyIndex, true)
            hasRenderedFrame = true
            onFrameRendered(decodeMs, encMs, configuredWidth, configuredHeight)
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
