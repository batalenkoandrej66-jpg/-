package com.example.data.remote

import android.graphics.Bitmap
import android.view.Surface
import com.example.data.local.PcProfileEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

data class StreamTelemetry(
    val fps: Int = 0,
    val latencyMs: Int = -1,
    val bitrateMbps: Float = 0f,
    val frameEncodeMs: Int = 0,
    val frameDecodeMs: Int = 0,
    val lossPercent: Float = 0f,
    val codecLabel: String = "JPEG",
    val transportLabel: String = "WS",
    val networkLabel: String = "Wi-Fi",
    val remoteWidth: Int = 1280,
    val remoteHeight: Int = 720,
    val isH264Active: Boolean = false
)

sealed interface RemoteSessionState {
    data object Disconnected : RemoteSessionState
    data class Connecting(val target: String) : RemoteSessionState
    data class Authenticating(val protocolLabel: String) : RemoteSessionState
    data class Streaming(
        val frame: Bitmap?,
        val remoteWidth: Int,
        val remoteHeight: Int,
        val fps: Int,
        val latencyMs: Int,
        val serverName: String,
        val bitrateMbps: Float = 0f,
        val frameDecodeMs: Int = 0,
        val lossPercent: Float = 0f,
        val networkLabel: String = "Wi-Fi",
        val isH264Active: Boolean = false
    ) : RemoteSessionState
    data class Error(
        val title: String,
        val message: String
    ) : RemoteSessionState
}

interface RemoteClient {
    val state: StateFlow<RemoteSessionState>
    val telemetry: StateFlow<StreamTelemetry>
        get() = DefaultTelemetryFlow
    val events: Flow<RemoteSessionEvent>
        get() = emptyFlow()
    suspend fun connect(profile: PcProfileEntity)
    fun sendInput(event: RemoteInputEvent)
    fun attachVideoSurface(surface: Surface?) {}
    fun disconnect(reason: String = "Отключено пользователем")
}

private val DefaultTelemetryFlow: StateFlow<StreamTelemetry> = MutableStateFlow(StreamTelemetry())
