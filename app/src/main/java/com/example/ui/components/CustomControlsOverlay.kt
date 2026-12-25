package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.data.local.CustomActionType
import com.example.data.local.CustomButtonItem
import com.example.data.local.CustomButtonShape
import com.example.data.local.CustomControlOptions
import com.example.data.remote.GamepadButton
import com.example.data.remote.MouseButton
import com.example.data.remote.RemoteInputEvent
import com.example.data.remote.SystemShortcut
import kotlin.math.roundToInt

@Composable
fun customSlotColor(slot: Int): Color = when (slot) {
    0 -> MaterialTheme.colorScheme.primary
    1 -> MaterialTheme.colorScheme.secondary
    2 -> MaterialTheme.colorScheme.tertiary
    3 -> MaterialTheme.colorScheme.error
    else -> Color(0xFFFFCA28)
}

@Composable
fun CustomControlsOverlay(
    buttons: List<CustomButtonItem>,
    opacity: Float,
    scale: Float,
    hapticsEnabled: Boolean,
    editMode: Boolean,
    onInput: (RemoteInputEvent) -> Unit,
    onMoveButton: (id: String, normX: Float, normY: Float) -> Unit,
    onTapEditButton: (CustomButtonItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (editMode) Modifier.background(Color(0x5506090F))
                else Modifier
            )
    ) {
        val maxWpx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
        val maxHpx = with(density) { maxHeight.toPx().coerceAtLeast(1f) }

        buttons.forEach { item ->
            val btnSizeDp = (item.sizeDp * scale).coerceIn(48f, 112f).dp
            val widthDp = if (item.shape == CustomButtonShape.ROUND_RECT) btnSizeDp * 1.32f else btnSizeDp
            val heightDp = if (item.shape == CustomButtonShape.ROUND_RECT) (btnSizeDp * 0.80f).coerceAtLeast(48.dp) else btnSizeDp
            val widthPx = with(density) { widthDp.toPx() }
            val heightPx = with(density) { heightDp.toPx() }
            val color = customSlotColor(item.colorSlot)

            var dragOffsetX by remember(item.id, item.normX, editMode) { mutableFloatStateOf(0f) }
            var dragOffsetY by remember(item.id, item.normY, editMode) { mutableFloatStateOf(0f) }
            var pressed by remember(item.id) { mutableStateOf(false) }

            val centerX = (item.normX * maxWpx) + dragOffsetX
            val centerY = (item.normY * maxHpx) + dragOffsetY
            val clampedLeft = (centerX - widthPx / 2f).coerceIn(4f, (maxWpx - widthPx - 4f).coerceAtLeast(4f))
            val clampedTop = (centerY - heightPx / 2f).coerceIn(4f, (maxHpx - heightPx - 4f).coerceAtLeast(4f))
            val shape = if (item.shape == CustomButtonShape.CIRCLE) CircleShape else RoundedCornerShape(14.dp)

            Box(
                modifier = Modifier
                    .offset { IntOffset(clampedLeft.roundToInt(), clampedTop.roundToInt()) }
                    .width(widthDp)
                    .height(heightDp)
                    .alpha(if (editMode) 0.96f else opacity)
                    .clip(shape)
                    .background(
                        when {
                            pressed -> color.copy(alpha = 0.58f)
                            editMode -> color.copy(alpha = 0.24f)
                            else -> Color(0xFF0E141D).copy(alpha = 0.72f)
                        }
                    )
                    .border(
                        width = if (pressed || editMode) 2.2.dp else 1.5.dp,
                        color = color.copy(alpha = if (pressed || editMode) 1f else 0.80f),
                        shape = shape
                    )
                    .testTag("custom_btn_${item.id}")
                    .then(
                        if (editMode) {
                            Modifier
                                .clickable { onTapEditButton(item) }
                                .pointerInput(item.id, maxWpx, maxHpx) {
                                    detectDragGestures(
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragOffsetX += dragAmount.x
                                            dragOffsetY += dragAmount.y
                                        },
                                        onDragEnd = {
                                            val nx = (((item.normX * maxWpx) + dragOffsetX) / maxWpx).coerceIn(0.05f, 0.95f)
                                            val ny = (((item.normY * maxHpx) + dragOffsetY) / maxHpx).coerceIn(0.07f, 0.93f)
                                            dragOffsetX = 0f
                                            dragOffsetY = 0f
                                            onMoveButton(item.id, nx, ny)
                                        },
                                        onDragCancel = {
                                            dragOffsetX = 0f
                                            dragOffsetY = 0f
                                        }
                                    )
                                }
                        } else {
                            Modifier.pointerInput(item.id, item.actionType, item.actionValue, hapticsEnabled) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val id = down.id
                                    down.consume()
                                    pressed = true
                                    if (hapticsEnabled) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    dispatchCustomButton(item, true, onInput)
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == id } ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            break
                                        }
                                        change.consume()
                                    }
                                    pressed = false
                                    dispatchCustomButton(item, false, onInput)
                                }
                            }
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (editMode) {
                    Icon(
                        imageVector = Icons.Rounded.OpenWith,
                        contentDescription = null,
                        tint = color.copy(alpha = 0.35f),
                        modifier = Modifier
                            .size(16.dp)
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                    )
                }
                Text(
                    text = item.label,
                    style = if (item.label.length <= 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelSmall,
                    color = if (pressed) Color(0xFF0A0E14) else color,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
    }
}

private fun dispatchCustomButton(
    item: CustomButtonItem,
    pressed: Boolean,
    onInput: (RemoteInputEvent) -> Unit
) {
    when (item.actionType) {
        CustomActionType.KEY -> {
            onInput(RemoteInputEvent.KeyState(item.actionValue, pressed))
        }
        CustomActionType.MOUSE_BTN -> {
            val btn = runCatching { MouseButton.valueOf(item.actionValue) }.getOrDefault(MouseButton.LEFT)
            onInput(RemoteInputEvent.MouseButtonState(btn, pressed))
        }
        CustomActionType.GAMEPAD_BTN -> {
            val btn = runCatching { GamepadButton.valueOf(item.actionValue) }.getOrDefault(GamepadButton.A)
            if (btn == GamepadButton.LT) {
                onInput(RemoteInputEvent.GamepadTrigger("left", if (pressed) 1f else 0f))
            } else if (btn == GamepadButton.RT) {
                onInput(RemoteInputEvent.GamepadTrigger("right", if (pressed) 1f else 0f))
            }
            onInput(RemoteInputEvent.GamepadButtonState(btn, pressed))
        }
        CustomActionType.SHORTCUT -> {
            if (pressed) {
                val sc = runCatching { SystemShortcut.valueOf(item.actionValue) }.getOrDefault(SystemShortcut.ESC)
                onInput(RemoteInputEvent.ShortcutCombo(sc))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomButtonEditorDialog(
    initial: CustomButtonItem?,
    onDismiss: () -> Unit,
    onSave: (CustomButtonItem) -> Unit,
    onDelete: ((CustomButtonItem) -> Unit)? = null
) {
    var actionType by remember { mutableStateOf(initial?.actionType ?: CustomActionType.KEY) }
    var actionValue by remember { mutableStateOf(initial?.actionValue ?: "space") }
    var label by remember { mutableStateOf(initial?.label ?: "SPACE") }
    var shape by remember { mutableStateOf(initial?.shape ?: CustomButtonShape.CIRCLE) }
    var sizeDp by remember { mutableFloatStateOf(initial?.sizeDp ?: 62f) }
    var colorSlot by remember { mutableIntStateOf(initial?.colorSlot ?: 0) }
    var customKeyText by remember {
        mutableStateOf(
            if (initial?.actionType == CustomActionType.KEY && initial.actionValue.length == 1) initial.actionValue else ""
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Text(if (initial == null) "Новая кнопка" else "Настройка кнопки")
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(8) },
                    label = { Text("Подпись на кнопке") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_btn_label_input")
                )

                Text(
                    text = "Действие",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CustomActionType.entries.forEach { t ->
                        FilterChip(
                            selected = actionType == t,
                            onClick = {
                                actionType = t
                                val firstPair = when (t) {
                                    CustomActionType.KEY -> CustomControlOptions.keyPresets.first()
                                    CustomActionType.MOUSE_BTN -> CustomControlOptions.mousePresets.first()
                                    CustomActionType.GAMEPAD_BTN -> CustomControlOptions.gamepadPresets.first()
                                    CustomActionType.SHORTCUT -> CustomControlOptions.shortcutPresets.first()
                                }
                                actionValue = firstPair.second
                                label = firstPair.first
                            },
                            label = { Text(t.displayName) }
                        )
                    }
                }

                val presets = when (actionType) {
                    CustomActionType.KEY -> CustomControlOptions.keyPresets
                    CustomActionType.MOUSE_BTN -> CustomControlOptions.mousePresets
                    CustomActionType.GAMEPAD_BTN -> CustomControlOptions.gamepadPresets
                    CustomActionType.SHORTCUT -> CustomControlOptions.shortcutPresets
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    presets.forEach { (btnLabel, btnVal) ->
                        FilterChip(
                            selected = actionValue.equals(btnVal, ignoreCase = true),
                            onClick = {
                                actionValue = btnVal
                                label = btnLabel
                                if (actionType == CustomActionType.KEY && btnVal.length == 1) {
                                    customKeyText = btnVal
                                }
                            },
                            label = { Text(btnLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                }

                if (actionType == CustomActionType.KEY) {
                    OutlinedTextField(
                        value = customKeyText,
                        onValueChange = { raw ->
                            val clean = raw.lowercase().take(12)
                            customKeyText = clean
                            if (clean.isNotBlank()) {
                                actionValue = clean
                                label = clean.uppercase().take(6)
                            }
                        },
                        label = { Text("Или своя клавиша (a-z, 0-9, f1..f12)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CustomButtonShape.entries.forEach { s ->
                        FilterChip(
                            selected = shape == s,
                            onClick = { shape = s },
                            label = { Text(s.displayName) }
                        )
                    }
                }

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Размер", style = MaterialTheme.typography.labelMedium)
                        Text("${sizeDp.roundToInt()} dp", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = sizeDp,
                        onValueChange = { sizeDp = it },
                        valueRange = 48f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Цвет", style = MaterialTheme.typography.labelMedium)
                    (0..4).forEach { slot ->
                        val c = customSlotColor(slot)
                        val selected = colorSlot == slot
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable { colorSlot = slot }
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = c.copy(alpha = if (selected) 0.92f else 0.35f),
                                border = BorderStroke(
                                    if (selected) 2.5.dp else 1.dp,
                                    if (selected) Color.White else c
                                ),
                                modifier = Modifier.size(30.dp)
                            ) {}
                        }
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (initial != null && onDelete != null) {
                    TextButton(
                        onClick = { onDelete(initial) },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Удалить")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Отмена")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val saved = (initial ?: CustomButtonItem(label = label)).copy(
                        label = label.trim().ifBlank { actionValue.uppercase().take(6) },
                        actionType = actionType,
                        actionValue = actionValue.trim().ifBlank { "space" },
                        shape = shape,
                        sizeDp = sizeDp,
                        colorSlot = colorSlot
                    )
                    onSave(saved)
                },
                modifier = Modifier.testTag("custom_btn_save")
            ) {
                Text("Сохранить")
            }
        }
    )
}
