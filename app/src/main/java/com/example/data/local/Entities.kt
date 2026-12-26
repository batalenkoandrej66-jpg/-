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
    val shortLabel: String,
    val jpegQuality: Int,
    val maxWidth: Int,
    val isAuto: Boolean = false
) {
    AUTO("Авто", "Auto", 62, 1280, isAuto = true),
    ULTRA_4K("Ультра 4K", "4K", 85, 3840),
    HIGH_2K("Высокое 2K", "2K", 80, 2560),
    BALANCED_1080P_HQ("Баланс", "1600p", 72, 1600),
    PERFORMANCE_1080P("Скорость", "1280p", 58, 1280),
    ECONOMY_540P("Бюджет", "540p", 46, 854),
    CUSTOM("Своё", "Custom", 72, 1600)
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
    val targetQuality: String = StreamQuality.AUTO.name,
    val targetFps: Int = 120,
    val presetId: Long = 1L,
    val lastConnectedAt: Long = 0L,
    val lastLatencyMs: Int = -1,
    val useTls: Boolean = false,
    val hostId: String = "",
    val tailscaleIp: String = "",
    val autoWake: Boolean = true
) {
    val protocolEnum: RemoteProtocol
        get() = runCatching { RemoteProtocol.valueOf(protocol) }.getOrDefault(RemoteProtocol.PULSEDECK_WS)

    val defaultModeEnum: ControlMode
        get() = runCatching { ControlMode.valueOf(defaultControlMode) }.getOrDefault(ControlMode.GAMEPAD)

    val qualityEnum: StreamQuality
        get() = when (targetQuality) {
            "TURBO", "ECO" -> StreamQuality.PERFORMANCE_1080P
            "BALANCED" -> StreamQuality.BALANCED_1080P_HQ
            "ULTRA" -> StreamQuality.HIGH_2K
            else -> runCatching { StreamQuality.valueOf(targetQuality) }
                .getOrDefault(StreamQuality.BALANCED_1080P_HQ)
        }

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
