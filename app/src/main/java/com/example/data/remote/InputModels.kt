package com.example.data.remote

enum class GamepadButton(val label: String) {
    A("A"),
    B("B"),
    X("X"),
    Y("Y"),
    LB("LB"),
    RB("RB"),
    LT("LT"),
    RT("RT"),
    START("START"),
    SELECT("BACK"),
    L3("L3"),
    R3("R3"),
    DPAD_UP("UP"),
    DPAD_DOWN("DOWN"),
    DPAD_LEFT("LEFT"),
    DPAD_RIGHT("RIGHT")
}

enum class MouseButton(val code: Int, val vncMask: Int) {
    LEFT(0, 1),
    MIDDLE(1, 2),
    RIGHT(2, 4)
}

enum class SystemShortcut(val label: String, val keys: List<String>, val vncKeysyms: List<Int>) {
    ESC("Esc", listOf("esc"), listOf(0xFF1B)),
    TAB("Tab", listOf("tab"), listOf(0xFF09)),
    ENTER("Enter", listOf("enter"), listOf(0xFF0D)),
    SPACE("Space", listOf("space"), listOf(0x0020)),
    WIN("Win", listOf("win"), listOf(0xFFEB)),
    ALT_TAB("Alt+Tab", listOf("alt", "tab"), listOf(0xFFE9, 0xFF09)),
    CTRL_ALT_DEL("Ctrl+Alt+Del", listOf("ctrl", "alt", "delete"), listOf(0xFFE3, 0xFFE9, 0xFFFF))
}

data class RemoteMonitor(
    val index: Int,
    val name: String,
    val width: Int,
    val height: Int
) {
    val label: String get() = "$name ($width×$height)"
}

data class RemoteResolution(
    val width: Int,
    val height: Int,
    val label: String
)

data class RemoteFileEntry(
    val name: String,
    val sizeBytes: Long,
    val modifiedMs: Long
)

data class ChatMessage(
    val id: String,
    val fromPhone: Boolean,
    val text: String,
    val timestampMs: Long
)

data class FileTransferProgress(
    val fileName: String,
    val isUpload: Boolean,
    val transferredBytes: Long,
    val totalBytes: Long,
    val active: Boolean
)

enum class RemoteSystemAction(val actionKey: String, val label: String) {
    TASKMGR("taskmgr", "Диспетчер задач"),
    LOCK("lock", "Блокировать экран"),
    MINIMIZE_ALL("minimize_all", "Рабочий стол"),
    ALT_TAB("alt_tab", "Все окна"),
    SCREENSHOT("screenshot", "Скриншот на ПК"),
    SLEEP("sleep", "Сон"),
    REBOOT("reboot", "Перезагрузка"),
    SHUTDOWN("shutdown", "Выключение")
}

enum class VideoCodecMode(val wireValue: String, val displayName: String) {
    AUTO_H264("auto_h264", "Авто H.264"),
    JPEG_ONLY("jpeg_only", "Только JPEG")
}

enum class TransportMode(val wireValue: String, val displayName: String) {
    AUTO_UDP("auto_udp", "Авто UDP/WS"),
    WS_ONLY("ws_only", "Только WS")
}

sealed interface RemoteSessionEvent {
    data class HostCapabilities(
        val monitorIdx: Int,
        val monitors: List<RemoteMonitor>,
        val resolutions: List<RemoteResolution>
    ) : RemoteSessionEvent
    data class HostIdentity(
        val hostId: String,
        val macAddress: String,
        val tailscaleIp: String
    ) : RemoteSessionEvent
    data class StreamInfo(
        val codec: String,
        val encoder: String,
        val transport: String,
        val bitrateMbps: Int,
        val encMs: Int
    ) : RemoteSessionEvent
    data class ClipboardReceived(val text: String) : RemoteSessionEvent
    data class ChatReceived(val message: ChatMessage) : RemoteSessionEvent
    data class FileListReceived(val files: List<RemoteFileEntry>, val folder: String) : RemoteSessionEvent
    data class FileDownloadReady(val fileName: String, val bytes: ByteArray) : RemoteSessionEvent
    data class FileProgress(val progress: FileTransferProgress) : RemoteSessionEvent
    data class AudioStatus(val enabled: Boolean, val message: String) : RemoteSessionEvent
    data class PrivacyStatus(val enabled: Boolean) : RemoteSessionEvent
    data class InputLockStatus(val enabled: Boolean) : RemoteSessionEvent
    data class SystemNotice(val text: String, val ok: Boolean) : RemoteSessionEvent
}

sealed interface RemoteInputEvent {
    data class MouseMoveAbsolute(val normX: Float, val normY: Float) : RemoteInputEvent
    data class MouseMoveRelative(val dx: Float, val dy: Float) : RemoteInputEvent
    data class MouseButtonState(val button: MouseButton, val pressed: Boolean) : RemoteInputEvent
    data class MouseClick(val button: MouseButton) : RemoteInputEvent
    data class MouseScroll(val deltaY: Float) : RemoteInputEvent
    data class KeyState(val key: String, val pressed: Boolean) : RemoteInputEvent
    data class GamepadButtonState(val button: GamepadButton, val pressed: Boolean) : RemoteInputEvent
    data class GamepadStick(val stick: String, val x: Float, val y: Float) : RemoteInputEvent
    data class GamepadTrigger(val side: String, val value: Float) : RemoteInputEvent
    data class ShortcutCombo(val shortcut: SystemShortcut) : RemoteInputEvent
    data class TextInput(val text: String) : RemoteInputEvent
    data class TextUnicode(val text: String) : RemoteInputEvent
    data class ConfigUpdate(
        val jpegQuality: Int,
        val maxWidth: Int,
        val targetFps: Int,
        val trueColor: Boolean = false,
        val autoQuality: Boolean = false,
        val codecMode: VideoCodecMode = VideoCodecMode.AUTO_H264,
        val transportMode: TransportMode = TransportMode.AUTO_UDP,
        val bitrateMbps: Int = 16
    ) : RemoteInputEvent
    data object RequestIdr : RemoteInputEvent
    data class SwitchMonitor(val index: Int) : RemoteInputEvent
    data class SetResolution(val width: Int, val height: Int) : RemoteInputEvent
    data object RestoreResolution : RemoteInputEvent
    data object RequestClipboard : RemoteInputEvent
    data class SendClipboard(val text: String) : RemoteInputEvent
    data class SendChatMessage(val text: String) : RemoteInputEvent
    data object RequestFileList : RemoteInputEvent
    data class RequestFileDownload(val fileName: String) : RemoteInputEvent
    data class ToggleAudio(val enabled: Boolean) : RemoteInputEvent
    data class TogglePrivacy(val enabled: Boolean) : RemoteInputEvent
    data class ToggleInputLock(val enabled: Boolean) : RemoteInputEvent
    data class SystemCommand(val action: RemoteSystemAction) : RemoteInputEvent
    data object ResetAll : RemoteInputEvent
}
