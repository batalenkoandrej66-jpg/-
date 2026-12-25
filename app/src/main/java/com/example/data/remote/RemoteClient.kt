package com.example.data.remote

import android.graphics.Bitmap
import com.example.data.local.PcProfileEntity
import kotlinx.coroutines.flow.StateFlow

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
        val serverName: String
    ) : RemoteSessionState
    data class Error(
        val title: String,
        val message: String
    ) : RemoteSessionState
}

interface RemoteClient {
    val state: StateFlow<RemoteSessionState>
    suspend fun connect(profile: PcProfileEntity)
    fun sendInput(event: RemoteInputEvent)
    fun disconnect(reason: String = "Отключено пользователем")
}
