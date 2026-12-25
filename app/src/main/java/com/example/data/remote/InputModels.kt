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
    data class ConfigUpdate(val jpegQuality: Int, val maxWidth: Int, val targetFps: Int) : RemoteInputEvent
    data object ResetAll : RemoteInputEvent
}
