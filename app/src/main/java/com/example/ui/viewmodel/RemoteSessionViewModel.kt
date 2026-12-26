package com.example.ui.viewmodel

import android.content.Context
import android.view.Surface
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
import com.example.data.remote.ChatMessage
import com.example.data.remote.FileTransferProgress
import com.example.data.remote.PulseDeckWsClient
import com.example.data.remote.RemoteClient
import com.example.data.remote.RemoteFileEntry
import com.example.data.remote.RemoteInputEvent
import com.example.data.remote.RemoteMonitor
import com.example.data.remote.RemoteResolution
import com.example.data.remote.RemoteSessionEvent
import com.example.data.remote.RemoteSessionState
import com.example.data.remote.RemoteSystemAction
import com.example.data.remote.StreamTelemetry
import com.example.data.remote.TransportMode
import com.example.data.remote.VideoCodecMode
import com.example.data.remote.VncRfbClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.UUID

enum class ToolsDrawerTab(val label: String) {
    DISPLAY("Экран"),
    CONTROLS("Ввод"),
    CHAT("Чат"),
    FILES_PC("Файлы и ПК")
}

data class PendingDownloadFile(
    val fileName: String,
    val bytes: ByteArray
)

data class ActiveSessionUiState(
    val profile: PcProfileEntity? = null,
    val preset: ControlPresetEntity = ControlPresetEntity(name = "Экшен / Геймпад"),
    val sessionState: RemoteSessionState = RemoteSessionState.Disconnected,
    val controlMode: ControlMode = ControlMode.GAMEPAD,
    val mouseMode: MouseMode = MouseMode.ABSOLUTE,
    val scaleMode: ScaleMode = ScaleMode.FIT,
    val quality: StreamQuality = StreamQuality.BALANCED_1080P_HQ,
    val customWidth: Int = 1920,
    val customQuality: Int = 78,
    val targetFps: Int = 120,
    val trueColor: Boolean = false,
    val codecMode: VideoCodecMode = VideoCodecMode.AUTO_H264,
    val transportMode: TransportMode = TransportMode.AUTO_UDP,
    val bitrateMbps: Int = 16,
    val activeCodecLabel: String = "H264",
    val activeTransportLabel: String = "WS",
    val adaptiveAntiOcclusion: Boolean = true,
    val drawerOpen: Boolean = false,
    val drawerTab: ToolsDrawerTab = ToolsDrawerTab.DISPLAY,
    val overlayOpacity: Float = 0.72f,
    val controlScale: Float = 1.0f,
    val mouseSensitivity: Float = 1.35f,
    val showShortcutsBar: Boolean = false,
    val customButtons: List<CustomButtonItem> = emptyList(),
    val editLayoutMode: Boolean = false,
    val zoomScale: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val monitors: List<RemoteMonitor> = emptyList(),
    val activeMonitorIdx: Int = 1,
    val resolutions: List<RemoteResolution> = emptyList(),
    val audioEnabled: Boolean = false,
    val audioVolume: Float = 1f,
    val privacyEnabled: Boolean = false,
    val inputLocked: Boolean = false,
    val clipboardText: String = "",
    val chatMessages: List<ChatMessage> = emptyList(),
    val unreadChatCount: Int = 0,
    val remoteFiles: List<RemoteFileEntry> = emptyList(),
    val remoteFolder: String = "~/Downloads/PulseDeck",
    val fileProgress: FileTransferProgress? = null,
    val confirmSystemAction: RemoteSystemAction? = null,
    val noticeText: String? = null
)

class RemoteSessionViewModel(
    private val repository: PulseDeckRepository,
    private val okHttpClient: OkHttpClient,
    private val appContext: Context? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(ActiveSessionUiState())
    val uiState: StateFlow<ActiveSessionUiState> = _uiState.asStateFlow()

    private val _downloadReady = MutableSharedFlow<PendingDownloadFile>(extraBufferCapacity = 4)
    val downloadReady: SharedFlow<PendingDownloadFile> = _downloadReady.asSharedFlow()

    private val _clipboardToPhone = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val clipboardToPhone: SharedFlow<String> = _clipboardToPhone.asSharedFlow()

    private val _telemetry = MutableStateFlow(StreamTelemetry())
    val telemetry: StateFlow<StreamTelemetry> = _telemetry.asStateFlow()

    private var activeClient: RemoteClient? = null
    private var stateCollectorJob: Job? = null
    private var telemetryCollectorJob: Job? = null
    private var eventCollectorJob: Job? = null
    private var pendingSurface: Surface? = null
    private var sessionStartedAt: Long = 0L
    private var connectedMarked: Boolean = false
    private val latencySamples = mutableListOf<Int>()
    private val fpsSamples = mutableListOf<Int>()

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

            val q = profile.qualityEnum
            _uiState.value = ActiveSessionUiState(
                profile = profile,
                preset = preset,
                sessionState = RemoteSessionState.Connecting(profile.displayAddress),
                controlMode = profile.defaultModeEnum,
                mouseMode = preset.mouseModeEnum,
                scaleMode = ScaleMode.FIT,
                quality = q,
                customWidth = q.maxWidth,
                customQuality = q.jpegQuality,
                targetFps = profile.targetFps.coerceIn(15, 144),
                drawerOpen = false,
                drawerTab = ToolsDrawerTab.DISPLAY,
                overlayOpacity = preset.overlayOpacity,
                controlScale = preset.controlScale,
                mouseSensitivity = preset.mouseSensitivity,
                customButtons = decodedButtons
            )

            val client: RemoteClient = when (profile.protocolEnum) {
                RemoteProtocol.PULSEDECK_WS -> PulseDeckWsClient(okHttpClient, appContext)
                RemoteProtocol.VNC_RFB -> VncRfbClient()
            }
            activeClient = client
            pendingSurface?.let { surf ->
                if (surf.isValid) client.attachVideoSurface(surf)
            }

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

            telemetryCollectorJob = viewModelScope.launch {
                client.telemetry.collect { tm ->
                    _telemetry.value = tm
                }
            }

            eventCollectorJob = viewModelScope.launch {
                client.events.collect { ev -> handleSessionEvent(ev) }
            }

            client.connect(profile)
        }
    }

    fun attachVideoSurface(surface: Surface?) {
        pendingSurface = surface
        activeClient?.attachVideoSurface(surface)
    }

    private fun handleSessionEvent(ev: RemoteSessionEvent) {
        when (ev) {
            is RemoteSessionEvent.HostCapabilities -> {
                _uiState.update {
                    it.copy(
                        activeMonitorIdx = ev.monitorIdx,
                        monitors = ev.monitors.ifEmpty { it.monitors },
                        resolutions = ev.resolutions.ifEmpty { it.resolutions }
                    )
                }
            }
            is RemoteSessionEvent.HostIdentity -> {
                val activeProfile = _uiState.value.profile
                if (activeProfile != null && activeProfile.id != 0L) {
                    val updated = activeProfile.copy(
                        hostId = ev.hostId.ifBlank { activeProfile.hostId },
                        macAddress = ev.macAddress.ifBlank { activeProfile.macAddress },
                        tailscaleIp = ev.tailscaleIp.ifBlank { activeProfile.tailscaleIp }
                    )
                    _uiState.update { it.copy(profile = updated) }
                    viewModelScope.launch {
                        repository.updateHostIdentity(
                            id = activeProfile.id,
                            hostId = ev.hostId,
                            macAddress = ev.macAddress,
                            tailscaleIp = ev.tailscaleIp
                        )
                    }
                }
            }
            is RemoteSessionEvent.StreamInfo -> {
                val cLabel = when {
                    ev.codec.equals("h264", true) && ev.encoder.equals("nvenc", true) -> "H264 NVENC"
                    ev.codec.equals("h264", true) && ev.encoder.equals("x264", true) -> "H264 x264"
                    ev.codec.equals("h264", true) -> "H264"
                    else -> "JPEG"
                }
                _uiState.update {
                    it.copy(
                        activeCodecLabel = cLabel,
                        activeTransportLabel = ev.transport.uppercase()
                    )
                }
            }
            is RemoteSessionEvent.ClipboardReceived -> {
                _uiState.update {
                    it.copy(clipboardText = ev.text, noticeText = "Буфер обмена скопирован с ПК")
                }
                _clipboardToPhone.tryEmit(ev.text)
            }
            is RemoteSessionEvent.ChatReceived -> {
                _uiState.update { st ->
                    val viewingChat = st.drawerOpen && st.drawerTab == ToolsDrawerTab.CHAT
                    st.copy(
                        chatMessages = st.chatMessages + ev.message,
                        unreadChatCount = if (viewingChat) 0 else st.unreadChatCount + 1,
                        noticeText = if (viewingChat) st.noticeText else "Чат: ${ev.message.text.take(40)}"
                    )
                }
            }
            is RemoteSessionEvent.FileListReceived -> {
                _uiState.update { it.copy(remoteFiles = ev.files, remoteFolder = ev.folder) }
            }
            is RemoteSessionEvent.FileDownloadReady -> {
                _downloadReady.tryEmit(PendingDownloadFile(ev.fileName, ev.bytes))
                _uiState.update { it.copy(noticeText = "Файл готов к сохранению: ${ev.fileName}") }
            }
            is RemoteSessionEvent.FileProgress -> {
                _uiState.update { it.copy(fileProgress = if (ev.progress.active) ev.progress else null) }
            }
            is RemoteSessionEvent.AudioStatus -> {
                _uiState.update { it.copy(audioEnabled = ev.enabled, noticeText = ev.message.ifBlank { null }) }
            }
            is RemoteSessionEvent.PrivacyStatus -> {
                _uiState.update { it.copy(privacyEnabled = ev.enabled) }
            }
            is RemoteSessionEvent.InputLockStatus -> {
                _uiState.update { it.copy(inputLocked = ev.enabled) }
            }
            is RemoteSessionEvent.SystemNotice -> {
                if (ev.text.isNotBlank()) {
                    _uiState.update { it.copy(noticeText = ev.text) }
                }
            }
        }
    }

    fun clearNotice() {
        _uiState.update { it.copy(noticeText = null) }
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
        _uiState.update {
            it.copy(
                controlMode = mode,
                editLayoutMode = if (mode != ControlMode.CUSTOM) false else it.editLayoutMode
            )
        }
    }

    fun toggleEditLayoutMode() {
        resetAllInputs()
        _uiState.update {
            val next = !it.editLayoutMode
            it.copy(
                controlMode = if (next) ControlMode.CUSTOM else it.controlMode,
                editLayoutMode = next,
                drawerOpen = false
            )
        }
    }

    fun addCustomButton(item: CustomButtonItem) {
        persistCustomButtons(_uiState.value.customButtons + item)
    }

    fun updateCustomButton(item: CustomButtonItem) {
        persistCustomButtons(_uiState.value.customButtons.map { if (it.id == item.id) item else it })
    }

    fun moveCustomButton(id: String, normX: Float, normY: Float) {
        persistCustomButtons(_uiState.value.customButtons.map {
            if (it.id == id) it.copy(normX = normX, normY = normY) else it
        })
    }

    fun deleteCustomButton(item: CustomButtonItem) {
        persistCustomButtons(_uiState.value.customButtons.filterNot { it.id == item.id })
    }

    fun applyCustomTemplate(buttons: List<CustomButtonItem>) {
        persistCustomButtons(buttons)
    }

    private fun persistCustomButtons(buttons: List<CustomButtonItem>) {
        val encoded = CustomControlsCodec.encode(buttons)
        val updatedPreset = _uiState.value.preset.copy(customButtonsJson = encoded)
        _uiState.update { it.copy(customButtons = buttons, preset = updatedPreset) }
        if (updatedPreset.id != 0L) {
            viewModelScope.launch { repository.savePreset(updatedPreset) }
        }
    }

    fun toggleMouseMode() {
        _uiState.update {
            val next = if (it.mouseMode == MouseMode.ABSOLUTE) MouseMode.RELATIVE else MouseMode.ABSOLUTE
            it.copy(mouseMode = next)
        }
    }

    fun setScaleMode(mode: ScaleMode) {
        _uiState.update { it.copy(scaleMode = mode, zoomScale = 1f, panX = 0f, panY = 0f) }
    }

    fun cycleScaleMode() {
        val next = when (_uiState.value.scaleMode) {
            ScaleMode.FIT -> ScaleMode.FILL
            ScaleMode.FILL -> ScaleMode.ORIGINAL
            ScaleMode.ORIGINAL -> ScaleMode.FIT
        }
        setScaleMode(next)
    }

    fun setZoomPan(scale: Float, panX: Float, panY: Float) {
        _uiState.update { it.copy(zoomScale = scale.coerceIn(1f, 4f), panX = panX, panY = panY) }
    }

    fun resetZoom() {
        _uiState.update { it.copy(zoomScale = 1f, panX = 0f, panY = 0f) }
    }

    fun setDrawerOpen(open: Boolean, tab: ToolsDrawerTab? = null) {
        _uiState.update { st ->
            val targetTab = tab ?: st.drawerTab
            val resetUnread = open && targetTab == ToolsDrawerTab.CHAT
            st.copy(
                drawerOpen = open,
                drawerTab = targetTab,
                unreadChatCount = if (resetUnread) 0 else st.unreadChatCount
            )
        }
        if (open && (tab == ToolsDrawerTab.FILES_PC || _uiState.value.drawerTab == ToolsDrawerTab.FILES_PC)) {
            requestFileList()
        }
    }

    fun selectDrawerTab(tab: ToolsDrawerTab) {
        _uiState.update {
            it.copy(
                drawerTab = tab,
                unreadChatCount = if (tab == ToolsDrawerTab.CHAT) 0 else it.unreadChatCount
            )
        }
        if (tab == ToolsDrawerTab.FILES_PC) {
            requestFileList()
        }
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

    fun toggleTrueColor(enabled: Boolean) {
        _uiState.update { it.copy(trueColor = enabled) }
        pushStreamConfig()
    }

    fun toggleAdaptiveAntiOcclusion(enabled: Boolean) {
        _uiState.update { it.copy(adaptiveAntiOcclusion = enabled) }
    }

    fun updateQuality(quality: StreamQuality) {
        _uiState.update {
            it.copy(
                quality = quality,
                customWidth = if (quality == StreamQuality.CUSTOM) it.customWidth else quality.maxWidth,
                customQuality = if (quality == StreamQuality.CUSTOM) it.customQuality else quality.jpegQuality
            )
        }
        pushStreamConfig()
    }

    fun updateCustomStreamParams(width: Int, jpegQuality: Int) {
        _uiState.update {
            it.copy(
                quality = StreamQuality.CUSTOM,
                customWidth = width.coerceIn(640, 3840),
                customQuality = jpegQuality.coerceIn(35, 95)
            )
        }
        pushStreamConfig()
    }

    fun updateTargetFps(fps: Int) {
        _uiState.update { it.copy(targetFps = fps.coerceIn(15, 144)) }
        pushStreamConfig()
    }

    fun updateCodecMode(mode: VideoCodecMode) {
        _uiState.update { it.copy(codecMode = mode) }
        pushStreamConfig()
    }

    fun updateTransportMode(mode: TransportMode) {
        _uiState.update { it.copy(transportMode = mode) }
        pushStreamConfig()
    }

    fun updateBitrateMbps(mbps: Int) {
        _uiState.update { it.copy(bitrateMbps = mbps.coerceIn(4, 40)) }
        pushStreamConfig()
    }

    fun requestKeyframe() {
        activeClient?.sendInput(RemoteInputEvent.RequestIdr)
        _uiState.update { it.copy(noticeText = "Запрошен ключевой кадр (IDR)") }
    }

    fun applyGameModePreset() {
        _uiState.update {
            it.copy(
                targetFps = 120,
                quality = StreamQuality.PERFORMANCE_1080P,
                customWidth = StreamQuality.PERFORMANCE_1080P.maxWidth,
                customQuality = StreamQuality.PERFORMANCE_1080P.jpegQuality,
                codecMode = VideoCodecMode.AUTO_H264,
                transportMode = TransportMode.AUTO_UDP,
                bitrateMbps = 22,
                trueColor = false,
                mouseMode = MouseMode.RELATIVE,
                noticeText = "Игровой режим: 120 FPS • H.264 UDP • 22 Мбит/с • FPS-мышь"
            )
        }
        pushStreamConfig()
        activeClient?.sendInput(RemoteInputEvent.RequestIdr)
    }

    fun applyBudgetModePreset() {
        _uiState.update {
            it.copy(
                targetFps = 60,
                quality = StreamQuality.ECONOMY_540P,
                customWidth = StreamQuality.ECONOMY_540P.maxWidth,
                customQuality = StreamQuality.ECONOMY_540P.jpegQuality,
                codecMode = VideoCodecMode.AUTO_H264,
                transportMode = TransportMode.AUTO_UDP,
                bitrateMbps = 6,
                trueColor = false,
                noticeText = "Бюджет-режим: 60 FPS • 540p • H.264 • 6 Мбит/с"
            )
        }
        pushStreamConfig()
        activeClient?.sendInput(RemoteInputEvent.RequestIdr)
    }

    private fun pushStreamConfig() {
        val st = _uiState.value
        val w = if (st.quality == StreamQuality.CUSTOM) st.customWidth else st.quality.maxWidth
        val q = if (st.quality == StreamQuality.CUSTOM) st.customQuality else st.quality.jpegQuality
        activeClient?.sendInput(
            RemoteInputEvent.ConfigUpdate(
                jpegQuality = q,
                maxWidth = w,
                targetFps = st.targetFps,
                trueColor = st.trueColor,
                autoQuality = st.quality.isAuto,
                codecMode = st.codecMode,
                transportMode = st.transportMode,
                bitrateMbps = st.bitrateMbps
            )
        )
    }

    fun switchMonitor(index: Int) {
        activeClient?.sendInput(RemoteInputEvent.SwitchMonitor(index))
    }

    fun setResolution(width: Int, height: Int) {
        activeClient?.sendInput(RemoteInputEvent.SetResolution(width, height))
    }

    fun restoreResolution() {
        activeClient?.sendInput(RemoteInputEvent.RestoreResolution)
    }

    fun toggleAudio(enabled: Boolean) {
        activeClient?.sendInput(RemoteInputEvent.ToggleAudio(enabled))
        _uiState.update { it.copy(audioEnabled = enabled) }
    }

    fun setAudioVolume(vol: Float) {
        val v = vol.coerceIn(0f, 1f)
        _uiState.update { it.copy(audioVolume = v) }
        (activeClient as? PulseDeckWsClient)?.setAudioVolume(v)
    }

    fun togglePrivacy(enabled: Boolean) {
        activeClient?.sendInput(RemoteInputEvent.TogglePrivacy(enabled))
    }

    fun toggleInputLock(enabled: Boolean) {
        activeClient?.sendInput(RemoteInputEvent.ToggleInputLock(enabled))
    }

    fun requestClipboardFromPc() {
        activeClient?.sendInput(RemoteInputEvent.RequestClipboard)
    }

    fun sendClipboardToPc(text: String) {
        activeClient?.sendInput(RemoteInputEvent.SendClipboard(text))
    }

    fun sendUnicodeText(text: String) {
        if (text.isNotEmpty()) {
            activeClient?.sendInput(RemoteInputEvent.TextUnicode(text))
        }
    }

    fun sendChatMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val msg = ChatMessage(
            id = UUID.randomUUID().toString(),
            fromPhone = true,
            text = trimmed,
            timestampMs = System.currentTimeMillis()
        )
        _uiState.update { it.copy(chatMessages = it.chatMessages + msg) }
        activeClient?.sendInput(RemoteInputEvent.SendChatMessage(trimmed))
    }

    fun requestFileList() {
        activeClient?.sendInput(RemoteInputEvent.RequestFileList)
    }

    fun uploadFileToPc(fileName: String, bytes: ByteArray) {
        val wsClient = activeClient as? PulseDeckWsClient
        if (wsClient == null) {
            _uiState.update { it.copy(noticeText = "Передача файлов работает только через PulseDeck WS") }
            return
        }
        wsClient.uploadFile(fileName, bytes)
    }

    fun requestFileDownload(fileName: String) {
        activeClient?.sendInput(RemoteInputEvent.RequestFileDownload(fileName))
    }

    fun triggerSystemAction(action: RemoteSystemAction) {
        if (action == RemoteSystemAction.REBOOT || action == RemoteSystemAction.SHUTDOWN) {
            _uiState.update { it.copy(confirmSystemAction = action) }
        } else {
            activeClient?.sendInput(RemoteInputEvent.SystemCommand(action))
        }
    }

    fun dismissSystemConfirm() {
        _uiState.update { it.copy(confirmSystemAction = null) }
    }

    fun confirmPendingSystemAction() {
        val act = _uiState.value.confirmSystemAction ?: return
        _uiState.update { it.copy(confirmSystemAction = null) }
        activeClient?.sendInput(RemoteInputEvent.SystemCommand(act))
    }

    fun endSession(reason: String = "Завершено пользователем") {
        stopActiveClient(recordLog = true, reason = reason)
        _uiState.update {
            it.copy(
                sessionState = RemoteSessionState.Disconnected,
                profile = null,
                editLayoutMode = false,
                drawerOpen = false
            )
        }
    }

    private fun stopActiveClient(recordLog: Boolean, reason: String = "Отключено") {
        val profile = _uiState.value.profile
        val shouldRecord = recordLog && profile != null && connectedMarked && sessionStartedAt > 0L

        stateCollectorJob?.cancel()
        stateCollectorJob = null
        telemetryCollectorJob?.cancel()
        telemetryCollectorJob = null
        eventCollectorJob?.cancel()
        eventCollectorJob = null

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
        private val okHttpClient: OkHttpClient,
        private val appContext: Context? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return RemoteSessionViewModel(repository, okHttpClient, appContext) as T
        }
    }
}
