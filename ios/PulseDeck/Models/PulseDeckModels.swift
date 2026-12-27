import Foundation

enum ControlMode: String, Codable, CaseIterable, Identifiable {
    case gamepad = "GAMEPAD"
    case touchpad = "TOUCHPAD"
    case hybrid = "HYBRID"
    case custom = "CUSTOM"
    case viewOnly = "VIEW_ONLY"

    var id: String { rawValue }
    var displayName: String {
        switch self {
        case .gamepad: return "Геймпад"
        case .touchpad: return "Тачпад"
        case .hybrid: return "Гибрид"
        case .custom: return "Своё"
        case .viewOnly: return "Экран"
        }
    }
}

enum MouseMode: String, Codable, CaseIterable, Identifiable {
    case absolute = "ABSOLUTE"
    case relative = "RELATIVE"

    var id: String { rawValue }
    var displayName: String {
        switch self {
        case .absolute: return "Абсолют"
        case .relative: return "FPS"
        }
    }
}

enum ScaleMode: String, Codable, CaseIterable, Identifiable {
    case fit = "FIT"
    case fill = "FILL"
    case original = "ORIGINAL"

    var id: String { rawValue }
    var displayName: String {
        switch self {
        case .fit: return "Вписать"
        case .fill: return "Заполнить"
        case .original: return "1:1"
        }
    }
}

enum StreamQuality: String, Codable, CaseIterable, Identifiable {
    case auto = "AUTO"
    case ultra4K = "ULTRA_4K"
    case high2K = "HIGH_2K"
    case balanced = "BALANCED_1080P_HQ"
    case performance = "PERFORMANCE_1080P"
    case economy540p = "ECONOMY_540P"
    case custom = "CUSTOM"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .auto: return "Авто"
        case .ultra4K: return "Ультра 4K"
        case .high2K: return "Высокое 2K"
        case .balanced: return "Баланс"
        case .performance: return "Скорость"
        case .economy540p: return "Бюджет"
        case .custom: return "Своё"
        }
    }

    var menuTitle: String {
        switch self {
        case .auto: return "Авто (под пинг)"
        case .ultra4K: return "Ультра 4K (3840px)"
        case .high2K: return "Высокое 2K (2560px)"
        case .balanced: return "Баланс 1080p HQ"
        case .performance: return "Скорость 1080p"
        case .economy540p: return "Бюджет 540p (макс. FPS)"
        case .custom: return "Своё (слайдеры)"
        }
    }

    var shortLabel: String {
        switch self {
        case .auto: return "Auto"
        case .ultra4K: return "4K"
        case .high2K: return "2K"
        case .balanced: return "1600p"
        case .performance: return "1280p"
        case .economy540p: return "540p"
        case .custom: return "Custom"
        }
    }

    var jpegQuality: Int {
        switch self {
        case .auto: return 62
        case .ultra4K: return 85
        case .high2K: return 80
        case .balanced: return 72
        case .performance: return 58
        case .economy540p: return 46
        case .custom: return 72
        }
    }

    var maxWidth: Int {
        switch self {
        case .auto: return 1280
        case .ultra4K: return 3840
        case .high2K: return 2560
        case .balanced: return 1600
        case .performance: return 1280
        case .economy540p: return 854
        case .custom: return 1600
        }
    }

    var isAuto: Bool { self == .auto }
}

enum VideoCodecMode: String, Codable, CaseIterable, Identifiable {
    case autoH264 = "auto_h264"
    case jpegOnly = "jpeg_only"

    var id: String { rawValue }
    var displayName: String {
        switch self {
        case .autoH264: return "Авто H.264"
        case .jpegOnly: return "Только JPEG"
        }
    }
}

enum TransportMode: String, Codable, CaseIterable, Identifiable {
    case autoUdp = "auto_udp"
    case wsOnly = "ws_only"

    var id: String { rawValue }
    var displayName: String {
        switch self {
        case .autoUdp: return "Авто UDP/WS"
        case .wsOnly: return "Только WS"
        }
    }
}

enum MouseButton: String, Codable {
    case left, middle, right
}

enum GamepadButton: String, CaseIterable {
    case A, B, X, Y, LB, RB, LT, RT, START, SELECT, L3, R3
    case DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT
}

enum SystemShortcut: String, CaseIterable, Identifiable {
    case esc, tab, enter, space, win, altTab, ctrlAltDel

    var id: String { rawValue }
    var label: String {
        switch self {
        case .esc: return "Esc"
        case .tab: return "Tab"
        case .enter: return "Enter"
        case .space: return "Space"
        case .win: return "Win"
        case .altTab: return "Alt+Tab"
        case .ctrlAltDel: return "Ctrl+Alt+Del"
        }
    }

    var keys: [String] {
        switch self {
        case .esc: return ["esc"]
        case .tab: return ["tab"]
        case .enter: return ["enter"]
        case .space: return ["space"]
        case .win: return ["win"]
        case .altTab: return ["alt", "tab"]
        case .ctrlAltDel: return ["ctrl", "alt", "delete"]
        }
    }
}

enum RemoteSystemAction: String, CaseIterable, Identifiable {
    case taskmgr = "taskmgr"
    case lock = "lock"
    case minimizeAll = "minimize_all"
    case altTab = "alt_tab"
    case screenshot = "screenshot"
    case sleep = "sleep"
    case reboot = "reboot"
    case shutdown = "shutdown"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .taskmgr: return "Диспетчер задач"
        case .lock: return "Блокировать экран"
        case .minimizeAll: return "Рабочий стол"
        case .altTab: return "Все окна"
        case .screenshot: return "Скриншот на ПК"
        case .sleep: return "Сон"
        case .reboot: return "Перезагрузка"
        case .shutdown: return "Выключение"
        }
    }

    var isDestructive: Bool {
        self == .sleep || self == .reboot || self == .shutdown
    }
}

struct SavedPcProfile: Codable, Identifiable, Equatable {
    var id: UUID = UUID()
    var name: String
    var ipAddress: String
    var port: Int = 8765
    var macAddress: String = ""
    var password: String = ""
    var defaultControlMode: ControlMode = .gamepad
    var targetQuality: StreamQuality = .balanced
    var targetFps: Int = 120
    var useTls: Bool = false
    var hostId: String = ""
    var tailscaleIp: String = ""
    var autoWake: Bool = true
    var lastConnectedAt: TimeInterval = 0
    var lastLatencyMs: Int = -1

    var displayAddress: String {
        if useTls && port == 443 { return ipAddress }
        return "\(ipAddress):\(port)"
    }
}

enum CustomButtonActionType: String, Codable, CaseIterable {
    case key = "KEY"
    case mouse = "MOUSE"
    case gamepad = "GAMEPAD"
}

struct CustomButtonItem: Codable, Identifiable, Equatable {
    var id: String = UUID().uuidString
    var label: String
    var actionType: CustomButtonActionType
    var value: String
    var xFraction: CGFloat
    var yFraction: CGFloat
    var sizeDp: CGFloat = 56
    var isCircle: Bool = true
}

struct DiscoveredHost: Identifiable, Equatable {
    var id: String { "\(ipAddress):\(port)" }
    let ipAddress: String
    let port: Int
    let latencyMs: Int
    var name: String = ""
    var hostId: String = ""
    var macAddress: String = ""
    var tailscaleIp: String = ""
}

struct RemoteMonitor: Identifiable, Equatable {
    let index: Int
    let name: String
    let width: Int
    let height: Int
    var id: Int { index }
    var label: String { "\(name) (\(width)×\(height))" }
}

struct RemoteResolution: Identifiable, Equatable {
    let width: Int
    let height: Int
    let label: String
    var id: String { "\(width)x\(height)" }
}

struct RemoteFileEntry: Identifiable, Equatable {
    let name: String
    let sizeBytes: Int64
    let modifiedMs: Int64
    var id: String { name }

    var formattedSize: String {
        let kb = Double(sizeBytes) / 1024.0
        if kb < 1024 { return String(format: "%.0f КБ", max(1, kb)) }
        let mb = kb / 1024.0
        return String(format: "%.1f МБ", mb)
    }
}

struct ChatMessage: Identifiable, Equatable {
    let id: String
    let fromPhone: Bool
    let text: String
    let timestampMs: Int64
}

struct FileTransferProgress: Equatable {
    let fileName: String
    let isUpload: Bool
    let transferredBytes: Int64
    let totalBytes: Int64
    let active: Bool
}

struct StreamTelemetry: Equatable {
    var fps: Int = 0
    var latencyMs: Int = -1
    var bitrateMbps: Float = 0
    var encodeMs: Int = 0
    var decodeMs: Int = 0
    var lossPercent: Float = 0
    var codecLabel: String = "H264"
    var transportLabel: String = "WS"
    var networkLabel: String = "Wi-Fi"
    var remoteWidth: Int = 1280
    var remoteHeight: Int = 720
    var isH264Active: Bool = false
}

enum RemoteSessionState: Equatable {
    case disconnected
    case connecting(String)
    case authenticating(String)
    case streaming(serverName: String, width: Int, height: Int, isH264: Bool)
    case error(title: String, message: String)
}

enum ToolsDrawerTab: String, CaseIterable, Identifiable {
    case display, controls, chat, filesPc

    var id: String { rawValue }
    var label: String {
        switch self {
        case .display: return "Экран"
        case .controls: return "Управление"
        case .chat: return "Чат"
        case .filesPc: return "Файлы и ПК"
        }
    }
}
