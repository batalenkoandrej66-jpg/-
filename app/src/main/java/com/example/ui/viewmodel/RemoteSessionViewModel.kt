package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.ControlMode
import com.example.data.local.ControlPresetEntity
import com.example.data.local.CustomButtonItem
import com.example.data.local.CustomControlTemplates
import com.example.data.local.CustomControlsCodec
import com.example.data.local.MouseMode
import com.example.data.local.PcProfileEntity
import com.example.data.local.PulseDeckRepository
import com.example.data.local.RemoteProtocol
import com.example.data.local.ScaleMode
import com.example.data.local.SessionLogEntity
import com.example.data.local.StreamQuality
import com.example.data.remote.PulseDeckWsClient
import com.example.data.remote.RemoteClient
import com.example.data.remote.RemoteInputEvent
import com.example.data.remote.RemoteSessionState
import com.example.data.remote.VncRfbClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

data class ActiveSessionUiState(
    val profile: PcProfileEntity? = null,
    val preset: ControlPresetEntity = ControlPresetEntity(name = "Экшен / Геймпад"),
    val sessionState: RemoteSessionState = RemoteSessionState.Disconnected,
    val controlMode: ControlMode = ControlMode.GAMEPAD,
    val mouseMode: MouseMode = MouseMode.ABSOLUTE,
    val scaleMode: ScaleMode = ScaleMode.FIT,
    val quality: StreamQuality = StreamQuality.BALANCED,
    val targetFps: Int = 60,
    val hudExpanded: Boolean = false,
    val overlayOpacity: Float = 0.72f,
    val controlScale: Float = 1.0f,
    val mouseSensitivity: Float = 1.35f,
    val showShortcutsBar: Boolean = false,
    val customButtons: List<CustomButtonItem> = emptyList(),
    val editLayoutMode: Boolean = false
)

class RemoteSessionViewModel(
    private val repository: PulseDeckRepository,
    private val okHttpClient: OkHttpClient
) : ViewModel() {

    private val _uiState = MutableStateFlow(ActiveSessionUiState())
    val uiState: StateFlow<ActiveSessionUiState> = _uiState.asStateFlow()

    private var activeClient: RemoteClient? = null
    private var stateCollectorJob: Job? = null
    private var sessionStartedAt: Long = 0L
    private var connectedMarked: Boolean = false
    private var latencySamples = mutableListOf<Int>()
    private var fpsSamples = mutableListOf<Int>()

    fun startSession(profile: PcProfileEntity) {
        stopActiveClient(recordLog = false)

        viewModelScope.launch {
            val preset = repository.getPresetById(profile.presetId)
                ?: ControlPresetEntity(name = "Экшен / Геймпад")
            val decodedButtons = CustomControlsCodec.decode(preset.customButtonsJson)
                .ifEmpty { CustomControlTemplates.wasdMouse() }

            sessionStartedAt = System.currentTimeMillis()
            connectedMarked = false
            latencySamples.clear()
            fpsSamples.clear()

            _uiState.value = ActiveSessionUiState(
                profile = profile,
                preset = preset,
                sessionState = RemoteSessionState.Connecting(profile.displayAddress),
                controlMode = profile.defaultModeEnum,
                mouseMode = preset.mouseModeEnum,
                scaleMode = ScaleMode.FIT,
                quality = profile.qualityEnum,
                targetFps = profile.targetFps,
                hudExpanded = false,
                overlayOpacity = preset.overlayOpacity,
                controlScale = preset.controlScale,
                mouseSensitivity = preset.mouseSensitivity,
                showShortcutsBar = false,
                customButtons = decodedButtons,
                editLayoutMode = false
            )

            val client: RemoteClient = when (profile.protocolEnum) {
                RemoteProtocol.PULSEDECK_WS -> PulseDeckWsClient(okHttpClient)
                RemoteProtocol.VNC_RFB -> VncRfbClient()
            }
            activeClient = client

            stateCollectorJob = viewModelScope.launch {
                client.state.collect { st ->
                    _uiState.update { it.copy(sessionState = st) }
                    if (st is RemoteSessionState.Streaming) {
                        if (st.latencyMs > 0) latencySamples.add(st.latencyMs)
                        if (st.fps > 0) fpsSamples.add(st.fps)
                        if (!connectedMarked) {
                            connectedMarked = true
                            repository.markConnected(profile.id, st.latencyMs)
                        }
                    }
                }
            }

            client.connect(profile)
        }
    }

    fun retryConnection() {
        val profile = _uiState.value.profile ?: return
        startSession(profile)
    }

    fun sendInput(event: RemoteInputEvent) {
        activeClient?.sendInput(event)
    }

    fun resetAllInputs() {
        activeClient?.sendInput(RemoteInputEvent.ResetAll)
    }

    fun setControlMode(mode: ControlMode) {
        resetAllInputs()
        _uiState.update { it.copy(controlMode = mode, editLayoutMode = if (mode != ControlMode.CUSTOM) false else it.editLayoutMode) }
    }

    fun toggleEditLayoutMode() {
        resetAllInputs()
        _uiState.update {
            val next = !it.editLayoutMode
            it.copy(
                controlMode = if (next) ControlMode.CUSTOM else it.controlMode,
                editLayoutMode = next,
                hudExpanded = false
            )
        }
    }

    fun addCustomButton(item: CustomButtonItem) {
        persistCustomButtons(_uiState.value.customButtons + item)
    }

    fun updateCustomButton(item: CustomButtonItem) {
        val updated = _uiState.value.customButtons.map { if (it.id == item.id) item else it }
        persistCustomButtons(updated)
    }

    fun moveCustomButton(id: String, normX: Float, normY: Float) {
        val updated = _uiState.value.customButtons.map {
            if (it.id == id) it.copy(normX = normX, normY = normY) else it
        }
        persistCustomButtons(updated)
    }

    fun deleteCustomButton(item: CustomButtonItem) {
        val updated = _uiState.value.customButtons.filterNot { it.id == item.id }
        persistCustomButtons(updated)
    }

    fun applyCustomTemplate(buttons: List<CustomButtonItem>) {
        persistCustomButtons(buttons)
    }

    private fun persistCustomButtons(buttons: List<CustomButtonItem>) {
        val encoded = CustomControlsCodec.encode(buttons)
        val updatedPreset = _uiState.value.preset.copy(customButtonsJson = encoded)
        _uiState.update { it.copy(customButtons = buttons, preset = updatedPreset) }
        if (updatedPreset.id != 0L) {
            viewModelScope.launch {
                repository.savePreset(updatedPreset)
            }
        }
    }

    fun toggleMouseMode() {
        _uiState.update {
            val next = if (it.mouseMode == MouseMode.ABSOLUTE) MouseMode.RELATIVE else MouseMode.ABSOLUTE
            it.copy(mouseMode = next)
        }
    }

    fun cycleScaleMode() {
        _uiState.update {
            val next = when (it.scaleMode) {
                ScaleMode.FIT -> ScaleMode.FILL
                ScaleMode.FILL -> ScaleMode.ORIGINAL
                ScaleMode.ORIGINAL -> ScaleMode.FIT
            }
            it.copy(scaleMode = next)
        }
    }

    fun toggleHudExpanded() {
        _uiState.update { it.copy(hudExpanded = !it.hudExpanded) }
    }

    fun toggleShortcutsBar() {
        _uiState.update { it.copy(showShortcutsBar = !it.showShortcutsBar) }
    }

    fun updateOverlayOpacity(value: Float) {
        _uiState.update { it.copy(overlayOpacity = value.coerceIn(0.25f, 1.0f)) }
    }

    fun updateControlScale(value: Float) {
        _uiState.update { it.copy(controlScale = value.coerceIn(0.7f, 1.3f)) }
    }

    fun updateQuality(quality: StreamQuality) {
        _uiState.update { it.copy(quality = quality) }
        val fps = _uiState.value.targetFps
        activeClient?.sendInput(RemoteInputEvent.ConfigUpdate(quality.jpegQuality, quality.maxWidth, fps))
    }

    fun updateTargetFps(fps: Int) {
        val clamped = fps.coerceIn(15, 120)
        _uiState.update { it.copy(targetFps = clamped) }
        val q = _uiState.value.quality
        activeClient?.sendInput(RemoteInputEvent.ConfigUpdate(q.jpegQuality, q.maxWidth, clamped))
    }

    fun endSession(reason: String = "Завершено пользователем") {
        stopActiveClient(recordLog = true, reason = reason)
        _uiState.update { it.copy(sessionState = RemoteSessionState.Disconnected, profile = null, editLayoutMode = false) }
    }

    private fun stopActiveClient(recordLog: Boolean, reason: String = "Отключено") {
        val profile = _uiState.value.profile
        val shouldRecord = recordLog && profile != null && connectedMarked && sessionStartedAt > 0L

        stateCollectorJob?.cancel()
        stateCollectorJob = null

        val client = activeClient
        activeClient = null
        if (client is PulseDeckWsClient) client.release()
        else if (client is VncRfbClient) client.release()
        else client?.disconnect(reason)

        if (shouldRecord && profile != null) {
            val dur = ((System.currentTimeMillis() - sessionStartedAt) / 1000L).toInt().coerceAtLeast(1)
            val avgPing = if (latencySamples.isNotEmpty()) latencySamples.average().toInt() else -1
            val avgFps = if (fpsSamples.isNotEmpty()) fpsSamples.average().toInt() else 0
            viewModelScope.launch {
                repository.recordSession(
                    SessionLogEntity(
                        pcId = profile.id,
                        pcName = profile.name,
                        protocol = profile.protocolEnum.displayName,
                        startedAt = sessionStartedAt,
                        durationSec = dur,
                        avgLatencyMs = avgPing,
                        avgFps = avgFps,
                        disconnectReason = reason
                    )
                )
            }
        }
        sessionStartedAt = 0L
        connectedMarked = false
    }

    override fun onCleared() {
        stopActiveClient(recordLog = false)
        super.onCleared()
    }

    class Factory(
        private val repository: PulseDeckRepository,
        private val okHttpClient: OkHttpClient
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return RemoteSessionViewModel(repository, okHttpClient) as T
        }
    }
}
