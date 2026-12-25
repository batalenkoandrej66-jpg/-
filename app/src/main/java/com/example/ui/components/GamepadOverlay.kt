package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.local.ControlPresetEntity
import com.example.data.remote.GamepadButton
import com.example.data.remote.RemoteInputEvent
import com.example.ui.theme.PadFaceA
import com.example.ui.theme.PadFaceB
import com.example.ui.theme.PadFaceX
import com.example.ui.theme.PadFaceY
import kotlin.math.hypot

@Composable
fun GamepadOverlay(
    preset: ControlPresetEntity,
    opacity: Float,
    scale: Float,
    showRightStick: Boolean = true,
    onInput: (RemoteInputEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val vibrateIfEnabled = {
        if (preset.hapticsEnabled) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    val stickSize = (118f * scale).dp
    val faceBtnSize = (54f * scale).dp
    val dpadBtnSize = (48f * scale).dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .alpha(opacity)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        // Shoulder triggers & bumpers (top-left & top-right)
        if (preset.showShoulderTriggers) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TriggerButton(
                    label = "LT",
                    accent = MaterialTheme.colorScheme.secondary,
                    width = (74f * scale).dp,
                    onPressChanged = { pressed ->
                        if (pressed) vibrateIfEnabled()
                        onInput(RemoteInputEvent.GamepadTrigger("left", if (pressed) 1f else 0f))
                        onInput(RemoteInputEvent.GamepadButtonState(GamepadButton.LT, pressed))
                    },
                    tag = "gp_lt"
                )
                TriggerButton(
                    label = "LB",
                    accent = MaterialTheme.colorScheme.primary,
                    width = (66f * scale).dp,
                    onPressChanged = { pressed ->
                        if (pressed) vibrateIfEnabled()
                        onInput(RemoteInputEvent.GamepadButtonState(GamepadButton.LB, pressed))
                    },
                    tag = "gp_lb"
                )
            }

            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TriggerButton(
                    label = "RB",
                    accent = MaterialTheme.colorScheme.primary,
                    width = (66f * scale).dp,
                    onPressChanged = { pressed ->
                        if (pressed) vibrateIfEnabled()
                        onInput(RemoteInputEvent.GamepadButtonState(GamepadButton.RB, pressed))
                    },
                    tag = "gp_rb"
                )
                TriggerButton(
                    label = "RT",
                    accent = MaterialTheme.colorScheme.secondary,
                    width = (74f * scale).dp,
                    onPressChanged = { pressed ->
                        if (pressed) vibrateIfEnabled()
                        onInput(RemoteInputEvent.GamepadTrigger("right", if (pressed) 1f else 0f))
                        onInput(RemoteInputEvent.GamepadButtonState(GamepadButton.RT, pressed))
                    },
                    tag = "gp_rt"
                )
            }
        }

        // Left cluster: Analog Stick + D-Pad
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AnalogStick(
                    label = "L",
                    size = stickSize,
                    accent = MaterialTheme.colorScheme.primary,
                    deadzone = preset.deadzone,
                    onStickChange = { x, y ->
                        onInput(RemoteInputEvent.GamepadStick("left", x, y))
                    },
                    tag = "gp_stick_left"
                )

                if (preset.showDpad) {
                    DpadCluster(
                        buttonSize = dpadBtnSize,
                        onButton = { btn, pressed ->
                            if (pressed) vibrateIfEnabled()
                            onInput(RemoteInputEvent.GamepadButtonState(btn, pressed))
                        }
                    )
                }
            }
        }

        // Bottom-center system buttons: BACK / START
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CenterPillButton(
                label = "BACK",
                onPressChanged = { pressed ->
                    if (pressed) vibrateIfEnabled()
                    onInput(RemoteInputEvent.GamepadButtonState(GamepadButton.SELECT, pressed))
                },
                tag = "gp_select"
            )
            CenterPillButton(
                label = "START",
                onPressChanged = { pressed ->
                    if (pressed) vibrateIfEnabled()
                    onInput(RemoteInputEvent.GamepadButtonState(GamepadButton.START, pressed))
                },
                tag = "gp_start"
            )
        }

        // Right cluster: Right Analog Stick + ABXY Diamond
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (showRightStick) {
                AnalogStick(
                    label = "R",
                    size = (98f * scale).dp,
                    accent = MaterialTheme.colorScheme.tertiary,
                    deadzone = preset.deadzone,
                    onStickChange = { x, y ->
                        val fy = if (preset.invertYAxis) -y else y
                        onInput(RemoteInputEvent.GamepadStick("right", x, fy))
                    },
                    tag = "gp_stick_right"
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy((-2).dp)
            ) {
                HoldCircleButton(
                    label = "Y",
                    color = PadFaceY,
                    size = faceBtnSize,
                    onPressChanged = { pressed ->
                        if (pressed) vibrateIfEnabled()
                        onInput(RemoteInputEvent.GamepadButtonState(GamepadButton.Y, pressed))
                    },
                    tag = "gp_y"
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy((42f * scale).dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HoldCircleButton(
                        label = "X",
                        color = PadFaceX,
                        size = faceBtnSize,
                        onPressChanged = { pressed ->
                            if (pressed) vibrateIfEnabled()
                            onInput(RemoteInputEvent.GamepadButtonState(GamepadButton.X, pressed))
                        },
                        tag = "gp_x"
                    )
                    HoldCircleButton(
                        label = "B",
                        color = PadFaceB,
                        size = faceBtnSize,
                        onPressChanged = { pressed ->
                            if (pressed) vibrateIfEnabled()
                            onInput(RemoteInputEvent.GamepadButtonState(GamepadButton.B, pressed))
                        },
                        tag = "gp_b"
                    )
                }
                HoldCircleButton(
                    label = "A",
                    color = PadFaceA,
                    size = faceBtnSize,
                    onPressChanged = { pressed ->
                        if (pressed) vibrateIfEnabled()
                        onInput(RemoteInputEvent.GamepadButtonState(GamepadButton.A, pressed))
                    },
                    tag = "gp_a"
                )
            }
        }
    }
}

@Composable
private fun AnalogStick(
    label: String,
    size: Dp,
    accent: Color,
    deadzone: Float,
    onStickChange: (Float, Float) -> Unit,
    tag: String
) {
    var knobOffset by remember { mutableStateOf(Offset.Zero) }
    var isDragging by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .size(size)
            .testTag(tag)
            .pointerInput(deadzone) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pointerId = down.id
                    val center = Offset(this.size.width / 2f, this.size.height / 2f)
                    val maxRadius = (minOf(this.size.width, this.size.height) / 2f) * 0.68f
                    isDragging = true

                    fun update(pos: Offset) {
                        val delta = pos - center
                        val dist = hypot(delta.x, delta.y)
                        val clamped = if (dist > maxRadius && dist > 0f) {
                            Offset(delta.x / dist * maxRadius, delta.y / dist * maxRadius)
                        } else {
                            delta
                        }
                        knobOffset = clamped
                        val normX = (clamped.x / maxRadius).coerceIn(-1f, 1f)
                        val normY = (clamped.y / maxRadius).coerceIn(-1f, 1f)
                        val mag = hypot(normX, normY)
                        if (mag < deadzone) {
                            onStickChange(0f, 0f)
                        } else {
                            onStickChange(normX, normY)
                        }
                    }

                    update(down.position)
                    down.consume()

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        update(change.position)
                        change.consume()
                    }
                    isDragging = false
                    knobOffset = Offset.Zero
                    onStickChange(0f, 0f)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = this.size.minDimension / 2f
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            // Base ring
            drawCircle(
                color = Color(0xFF0A0E14).copy(alpha = 0.55f),
                radius = radius - 2f,
                center = center
            )
            drawCircle(
                color = accent.copy(alpha = if (isDragging) 0.9f else 0.55f),
                radius = radius - 3f,
                center = center,
                style = Stroke(width = if (isDragging) 5f else 3f)
            )
            // Inner deadzone guide ring
            drawCircle(
                color = accent.copy(alpha = 0.18f),
                radius = radius * 0.42f,
                center = center,
                style = Stroke(width = 2f)
            )
            // Thumb knob
            val knobCenter = center + knobOffset
            drawCircle(
                color = accent.copy(alpha = if (isDragging) 0.55f else 0.3f),
                radius = radius * 0.40f,
                center = knobCenter
            )
            drawCircle(
                color = accent,
                radius = radius * 0.40f,
                center = knobCenter,
                style = Stroke(width = 3f)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accent.copy(alpha = 0.85f)
        )
    }
}

@Composable
private fun DpadCluster(
    buttonSize: Dp,
    onButton: (GamepadButton, Boolean) -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        HoldRectButton("▲", buttonSize, buttonSize, { onButton(GamepadButton.DPAD_UP, it) }, "gp_dpad_up")
        Row(horizontalArrangement = Arrangement.spacedBy(buttonSize * 0.65f)) {
            HoldRectButton("◀", buttonSize, buttonSize, { onButton(GamepadButton.DPAD_LEFT, it) }, "gp_dpad_left")
            HoldRectButton("▶", buttonSize, buttonSize, { onButton(GamepadButton.DPAD_RIGHT, it) }, "gp_dpad_right")
        }
        HoldRectButton("▼", buttonSize, buttonSize, { onButton(GamepadButton.DPAD_DOWN, it) }, "gp_dpad_down")
    }
}

@Composable
private fun HoldCircleButton(
    label: String,
    color: Color,
    size: Dp,
    onPressChanged: (Boolean) -> Unit,
    tag: String
) {
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .size(size.coerceAtLeast(48.dp))
            .clip(CircleShape)
            .background(
                if (pressed) color.copy(alpha = 0.55f) else Color(0xFF0E141D).copy(alpha = 0.68f)
            )
            .border(
                width = if (pressed) 2.5.dp else 1.8.dp,
                color = color.copy(alpha = if (pressed) 1f else 0.82f),
                shape = CircleShape
            )
            .testTag(tag)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val id = down.id
                    down.consume()
                    pressed = true
                    onPressChanged(true)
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
                    onPressChanged(false)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = if (pressed) Color(0xFF0A0E14) else color
        )
    }
}

@Composable
private fun HoldRectButton(
    label: String,
    width: Dp,
    height: Dp,
    onPressChanged: (Boolean) -> Unit,
    tag: String
) {
    var pressed by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.onSurface

    Box(
        modifier = Modifier
            .width(width.coerceAtLeast(48.dp))
            .height(height.coerceAtLeast(48.dp))
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (pressed) MaterialTheme.colorScheme.primary.copy(alpha = 0.48f)
                else Color(0xFF0E141D).copy(alpha = 0.65f)
            )
            .border(
                width = 1.2.dp,
                color = if (pressed) MaterialTheme.colorScheme.primary else accent.copy(alpha = 0.4f),
                shape = RoundedCornerShape(10.dp)
            )
            .testTag(tag)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val id = down.id
                    down.consume()
                    pressed = true
                    onPressChanged(true)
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
                    onPressChanged(false)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (pressed) Color(0xFF0A0E14) else accent
        )
    }
}

@Composable
private fun TriggerButton(
    label: String,
    accent: Color,
    width: Dp,
    onPressChanged: (Boolean) -> Unit,
    tag: String
) {
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .width(width.coerceAtLeast(56.dp))
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (pressed) accent.copy(alpha = 0.55f) else Color(0xFF0E141D).copy(alpha = 0.68f)
            )
            .border(
                width = 1.5.dp,
                color = accent.copy(alpha = if (pressed) 1f else 0.72f),
                shape = RoundedCornerShape(12.dp)
            )
            .testTag(tag)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val id = down.id
                    down.consume()
                    pressed = true
                    onPressChanged(true)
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
                    onPressChanged(false)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (pressed) Color(0xFF0A0E14) else accent
        )
    }
}

@Composable
private fun CenterPillButton(
    label: String,
    onPressChanged: (Boolean) -> Unit,
    tag: String
) {
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .width(68.dp)
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(
                if (pressed) MaterialTheme.colorScheme.primary.copy(alpha = 0.48f)
                else Color(0xFF0E141D).copy(alpha = 0.62f)
            )
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f),
                shape = RoundedCornerShape(24.dp)
            )
            .testTag(tag)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val id = down.id
                    down.consume()
                    pressed = true
                    onPressChanged(true)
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
                    onPressChanged(false)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
