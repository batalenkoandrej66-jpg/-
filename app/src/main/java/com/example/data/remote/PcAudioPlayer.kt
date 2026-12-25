package com.example.data.remote

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * Низкозадержечный плеер PCM-потока со звуковой карты ПК (WASAPI Loopback).
 * Формат пакета: [0x02, channels(uint8), rateLo, rateHi, ...int16 LE PCM...]
 */
class PcAudioPlayer {
    private var track: AudioTrack? = null
    private var currentRate = 0
    private var currentChannels = 0
    @Volatile
    private var muted = false
    @Volatile
    private var volume = 1.0f

    @Synchronized
    fun playPacket(packet: ByteArray) {
        if (packet.size <= 4 || packet[0] != 0x02.toByte()) return
        val channels = (packet[1].toInt() and 0xFF).coerceIn(1, 2)
        val rate = ((packet[2].toInt() and 0xFF) or ((packet[3].toInt() and 0xFF) shl 8)).coerceIn(8000, 48000)

        if (track == null || rate != currentRate || channels != currentChannels) {
            recreateTrack(rate, channels)
        }
        val t = track ?: return
        if (muted) return
        val pcmLen = packet.size - 4
        if (pcmLen <= 0) return
        runCatching {
            t.write(packet, 4, pcmLen, AudioTrack.WRITE_NON_BLOCKING)
        }
    }

    private fun recreateTrack(rate: Int, channels: Int) {
        releaseInternal()
        currentRate = rate
        currentChannels = channels
        val chMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(rate, chMask, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(4096)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(rate)
            .setChannelMask(chMask)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()
        runCatching {
            val audioTrack = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            audioTrack.setVolume(if (muted) 0f else volume)
            audioTrack.play()
            track = audioTrack
        }
    }

    fun setVolume(vol: Float) {
        volume = vol.coerceIn(0f, 1f)
        runCatching { track?.setVolume(if (muted) 0f else volume) }
    }

    fun setMuted(isMuted: Boolean) {
        muted = isMuted
        runCatching { track?.setVolume(if (muted) 0f else volume) }
    }

    @Synchronized
    fun release() {
        releaseInternal()
    }

    private fun releaseInternal() {
        val old = track
        track = null
        currentRate = 0
        currentChannels = 0
        if (old != null) {
            runCatching {
                old.pause()
                old.flush()
                old.release()
            }
        }
    }
}
