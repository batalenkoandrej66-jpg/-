package com.example.data.local

import com.example.data.remote.GamepadButton
import com.example.data.remote.MouseButton
import com.example.data.remote.SystemShortcut
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class CustomActionType(val displayName: String) {
    KEY("Клавиша"),
    MOUSE_BTN("Мышь"),
    GAMEPAD_BTN("Геймпад"),
    SHORTCUT("Комбо")
}

enum class CustomButtonShape(val displayName: String) {
    CIRCLE("Круг"),
    ROUND_RECT("Кнопка")
}

data class CustomButtonItem(
    val id: String = UUID.randomUUID().toString().take(8),
    val label: String,
    val actionType: CustomActionType = CustomActionType.KEY,
    val actionValue: String = "space",
    val normX: Float = 0.5f,
    val normY: Float = 0.5f,
    val sizeDp: Float = 60f,
    val shape: CustomButtonShape = CustomButtonShape.CIRCLE,
    val colorSlot: Int = 0
)

object CustomControlsCodec {
    fun encode(items: List<CustomButtonItem>): String {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("label", item.label)
                    put("type", item.actionType.name)
                    put("value", item.actionValue)
                    put("x", item.normX.coerceIn(0.04f, 0.96f).toDouble())
                    put("y", item.normY.coerceIn(0.06f, 0.94f).toDouble())
                    put("size", item.sizeDp.coerceIn(48f, 108f).toDouble())
                    put("shape", item.shape.name)
                    put("color", item.colorSlot.coerceIn(0, 4))
                }
            )
        }
        return arr.toString()
    }

    fun decode(json: String): List<CustomButtonItem> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val type = runCatching {
                        CustomActionType.valueOf(obj.optString("type", CustomActionType.KEY.name))
                    }.getOrDefault(CustomActionType.KEY)
                    val shape = runCatching {
                        CustomButtonShape.valueOf(obj.optString("shape", CustomButtonShape.CIRCLE.name))
                    }.getOrDefault(CustomButtonShape.CIRCLE)
                    add(
                        CustomButtonItem(
                            id = obj.optString("id", UUID.randomUUID().toString().take(8)),
                            label = obj.optString("label", "BTN"),
                            actionType = type,
                            actionValue = obj.optString("value", "space"),
                            normX = obj.optDouble("x", 0.5).toFloat().coerceIn(0.04f, 0.96f),
                            normY = obj.optDouble("y", 0.5).toFloat().coerceIn(0.06f, 0.94f),
                            sizeDp = obj.optDouble("size", 60.0).toFloat().coerceIn(48f, 108f),
                            shape = shape,
                            colorSlot = obj.optInt("color", 0).coerceIn(0, 4)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}

object CustomControlOptions {
    val keyPresets: List<Pair<String, String>> = listOf(
        "W" to "w", "A" to "a", "S" to "s", "D" to "d",
        "Space" to "space", "Shift" to "shift", "Ctrl" to "ctrl", "Alt" to "alt",
        "E" to "e", "F" to "f", "R" to "r", "Q" to "q",
        "G" to "g", "C" to "c", "V" to "v", "Z" to "z", "X" to "x",
        "Tab" to "tab", "Esc" to "esc", "Enter" to "enter",
        "1" to "1", "2" to "2", "3" to "3", "4" to "4", "5" to "5",
        "↑" to "up", "↓" to "down", "←" to "left", "→" to "right"
    )

    val mousePresets: List<Pair<String, String>> = listOf(
        "ЛКМ" to MouseButton.LEFT.name,
        "ПКМ" to MouseButton.RIGHT.name,
        "СКМ" to MouseButton.MIDDLE.name
    )

    val gamepadPresets: List<Pair<String, String>> = GamepadButton.entries.map { it.label to it.name }

    val shortcutPresets: List<Pair<String, String>> = SystemShortcut.entries.map { it.label to it.name }
}

object CustomControlTemplates {
    fun wasdMouse(): List<CustomButtonItem> = listOf(
        CustomButtonItem(id = "tpl_w", label = "W", actionType = CustomActionType.KEY, actionValue = "w", normX = 0.14f, normY = 0.56f, sizeDp = 58f, colorSlot = 0),
        CustomButtonItem(id = "tpl_a", label = "A", actionType = CustomActionType.KEY, actionValue = "a", normX = 0.07f, normY = 0.72f, sizeDp = 58f, colorSlot = 0),
        CustomButtonItem(id = "tpl_s", label = "S", actionType = CustomActionType.KEY, actionValue = "s", normX = 0.14f, normY = 0.85f, sizeDp = 58f, colorSlot = 0),
        CustomButtonItem(id = "tpl_d", label = "D", actionType = CustomActionType.KEY, actionValue = "d", normX = 0.21f, normY = 0.72f, sizeDp = 58f, colorSlot = 0),
        CustomButtonItem(id = "tpl_shift", label = "SHIFT", actionType = CustomActionType.KEY, actionValue = "shift", normX = 0.08f, normY = 0.36f, sizeDp = 64f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 2),
        CustomButtonItem(id = "tpl_esc", label = "ESC", actionType = CustomActionType.KEY, actionValue = "esc", normX = 0.08f, normY = 0.16f, sizeDp = 54f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 3),
        CustomButtonItem(id = "tpl_e", label = "E", actionType = CustomActionType.KEY, actionValue = "e", normX = 0.78f, normY = 0.54f, sizeDp = 56f, colorSlot = 1),
        CustomButtonItem(id = "tpl_f", label = "F", actionType = CustomActionType.KEY, actionValue = "f", normX = 0.88f, normY = 0.42f, sizeDp = 54f, colorSlot = 4),
        CustomButtonItem(id = "tpl_space", label = "ПРЫЖ.", actionType = CustomActionType.KEY, actionValue = "space", normX = 0.90f, normY = 0.64f, sizeDp = 66f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 1),
        CustomButtonItem(id = "tpl_lmb", label = "ЛКМ", actionType = CustomActionType.MOUSE_BTN, actionValue = MouseButton.LEFT.name, normX = 0.76f, normY = 0.78f, sizeDp = 68f, colorSlot = 0),
        CustomButtonItem(id = "tpl_rmb", label = "ПКМ", actionType = CustomActionType.MOUSE_BTN, actionValue = MouseButton.RIGHT.name, normX = 0.89f, normY = 0.82f, sizeDp = 62f, colorSlot = 2)
    )

    fun shooter(): List<CustomButtonItem> = listOf(
        CustomButtonItem(id = "sh_w", label = "W", actionType = CustomActionType.KEY, actionValue = "w", normX = 0.14f, normY = 0.55f, sizeDp = 58f, colorSlot = 0),
        CustomButtonItem(id = "sh_a", label = "A", actionType = CustomActionType.KEY, actionValue = "a", normX = 0.07f, normY = 0.71f, sizeDp = 58f, colorSlot = 0),
        CustomButtonItem(id = "sh_s", label = "S", actionType = CustomActionType.KEY, actionValue = "s", normX = 0.14f, normY = 0.85f, sizeDp = 58f, colorSlot = 0),
        CustomButtonItem(id = "sh_d", label = "D", actionType = CustomActionType.KEY, actionValue = "d", normX = 0.21f, normY = 0.71f, sizeDp = 58f, colorSlot = 0),
        CustomButtonItem(id = "sh_shift", label = "БЕГ", actionType = CustomActionType.KEY, actionValue = "shift", normX = 0.08f, normY = 0.34f, sizeDp = 62f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 1),
        CustomButtonItem(id = "sh_c", label = "ПРИС.", actionType = CustomActionType.KEY, actionValue = "c", normX = 0.26f, normY = 0.85f, sizeDp = 58f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 4),
        CustomButtonItem(id = "sh_fire", label = "ОГОНЬ", actionType = CustomActionType.MOUSE_BTN, actionValue = MouseButton.LEFT.name, normX = 0.84f, normY = 0.68f, sizeDp = 82f, colorSlot = 3),
        CustomButtonItem(id = "sh_aim", label = "ПРИЦЕЛ", actionType = CustomActionType.MOUSE_BTN, actionValue = MouseButton.RIGHT.name, normX = 0.90f, normY = 0.42f, sizeDp = 66f, colorSlot = 2),
        CustomButtonItem(id = "sh_r", label = "R", actionType = CustomActionType.KEY, actionValue = "r", normX = 0.72f, normY = 0.76f, sizeDp = 56f, colorSlot = 4),
        CustomButtonItem(id = "sh_sp", label = "ПРЫЖ.", actionType = CustomActionType.KEY, actionValue = "space", normX = 0.84f, normY = 0.88f, sizeDp = 64f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 1),
        CustomButtonItem(id = "sh_esc", label = "ESC", actionType = CustomActionType.KEY, actionValue = "esc", normX = 0.08f, normY = 0.16f, sizeDp = 54f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 3)
    )

    fun racing(): List<CustomButtonItem> = listOf(
        CustomButtonItem(id = "rc_l", label = "◀", actionType = CustomActionType.KEY, actionValue = "a", normX = 0.11f, normY = 0.74f, sizeDp = 78f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 0),
        CustomButtonItem(id = "rc_r", label = "▶", actionType = CustomActionType.KEY, actionValue = "d", normX = 0.25f, normY = 0.74f, sizeDp = 78f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 0),
        CustomButtonItem(id = "rc_gas", label = "ГАЗ", actionType = CustomActionType.KEY, actionValue = "w", normX = 0.88f, normY = 0.70f, sizeDp = 84f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 1),
        CustomButtonItem(id = "rc_brk", label = "ТОРМОЗ", actionType = CustomActionType.KEY, actionValue = "s", normX = 0.72f, normY = 0.78f, sizeDp = 72f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 3),
        CustomButtonItem(id = "rc_hb", label = "РУЧНИК", actionType = CustomActionType.KEY, actionValue = "space", normX = 0.88f, normY = 0.44f, sizeDp = 66f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 4),
        CustomButtonItem(id = "rc_nos", label = "НИТРО", actionType = CustomActionType.KEY, actionValue = "shift", normX = 0.11f, normY = 0.44f, sizeDp = 66f, shape = CustomButtonShape.ROUND_RECT, colorSlot = 2)
    )
}
