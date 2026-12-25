package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class RemoteProtocol(val displayName: String, val defaultPort: Int) {
    PULSEDECK_WS("PulseDeck WS", 8765),
    VNC_RFB("VNC (RFB)", 5900)
}

enum class ControlMode(val displayName: String) {
    GAMEPAD("Геймпад"),
    TOUCHPAD("Тачпад"),
    HYBRID("Гибрид"),
    CUSTOM("Своё"),
    VIEW_ONLY("Экран")
}

enum class StreamQuality(
    val displayName: String,
    val jpegQuality: Int,
    val maxWidth: Int
) {
    TURBO("Турбо", 62, 1280),
    ECO("Экономия", 55, 1080),
    BALANCED("Чёткий", 74, 1600),
    ULTRA("Ультра", 88, 1920)
}

enum class MouseMode(val displayName: String) {
    ABSOLUTE("Абсолют"),
    RELATIVE("FPS")
}

enum class ScaleMode(val displayName: String) {
    FIT("Вписать"),
    FILL("Заполнить"),
    ORIGINAL("1:1")
}

@Entity(tableName = "pc_profiles")
data class PcProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val ipAddress: String,
    val port: Int,
    val protocol: String = RemoteProtocol.PULSEDECK_WS.name,
    val macAddress: String = "",
    val password: String = "",
    val defaultControlMode: String = ControlMode.GAMEPAD.name,
    val targetQuality: String = StreamQuality.BALANCED.name,
    val targetFps: Int = 120,
    val presetId: Long = 1L,
    val lastConnectedAt: Long = 0L,
    val lastLatencyMs: Int = -1,
    val useTls: Boolean = false
) {
    val protocolEnum: RemoteProtocol
        get() = runCatching { RemoteProtocol.valueOf(protocol) }.getOrDefault(RemoteProtocol.PULSEDECK_WS)

    val defaultModeEnum: ControlMode
        get() = runCatching { ControlMode.valueOf(defaultControlMode) }.getOrDefault(ControlMode.GAMEPAD)

    val qualityEnum: StreamQuality
        get() = runCatching { StreamQuality.valueOf(targetQuality) }.getOrDefault(StreamQuality.BALANCED)

    val displayAddress: String
        get() = if (useTls && port == 443) ipAddress else "$ipAddress:$port"
}

@Entity(tableName = "control_presets")
data class ControlPresetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val overlayOpacity: Float = 0.72f,
    val controlScale: Float = 1.0f,
    val mouseSensitivity: Float = 1.35f,
    val invertYAxis: Boolean = false,
    val deadzone: Float = 0.12f,
    val hapticsEnabled: Boolean = true,
    val showShoulderTriggers: Boolean = true,
    val showDpad: Boolean = true,
    val defaultMouseMode: String = MouseMode.ABSOLUTE.name,
    val customButtonsJson: String = "[]",
    val customTouchpadEnabled: Boolean = true
) {
    val mouseModeEnum: MouseMode
        get() = runCatching { MouseMode.valueOf(defaultMouseMode) }.getOrDefault(MouseMode.ABSOLUTE)
}

@Entity(tableName = "session_logs")
data class SessionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pcId: Long,
    val pcName: String,
    val protocol: String,
    val startedAt: Long,
    val durationSec: Int,
    val avgLatencyMs: Int,
    val avgFps: Int,
    val disconnectReason: String
)
