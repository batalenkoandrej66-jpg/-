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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.MouseMode
import com.example.data.local.ScaleMode
import com.example.data.remote.MouseButton
import com.example.data.remote.RemoteInputEvent
import kotlin.math.abs
import kotlin.math.hypot

@Composable
fun TouchpadOverlay(
    mouseMode: MouseMode,
    sensitivity: Float,
    invertYAxis: Boolean,
    opacity: Float,
    showButtons: Boolean = true,
    passThrough: Boolean = false,
    remoteWidth: Int = 16,
    remoteHeight: Int = 9,
    scaleMode: ScaleMode = ScaleMode.FIT,
    onInput: (RemoteInputEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    var cursorIndicator by remember { mutableStateOf<Offset?>(null) }
    var cursorActive by remember { mutableStateOf(false) }

    fun mapToRemoteNormalized(pos: Offset, viewW: Int, viewH: Int): Pair<Float, Float> {
        val vw = viewW.coerceAtLeast(1).toFloat()
        val vh = viewH.coerceAtLeast(1).toFloat()
        if (scaleMode != ScaleMode.FIT || remoteWidth <= 0 || remoteHeight <= 0) {
            return (pos.x / vw).coerceIn(0f, 1f) to (pos.y / vh).coerceIn(0f, 1f)
        }
        val frameAspect = remoteWidth.toFloat() / remoteHeight.toFloat()
        val viewAspect = vw / vh
        val drawW: Float
        val drawH: Float
        val offX: Float
        val offY: Float
        if (viewAspect > frameAspect) {
            drawH = vh
            drawW = vh * frameAspect
            offX = (vw - drawW) / 2f
            offY = 0f
        } else {
            drawW = vw
            drawH = vw / frameAspect
            offX = 0f
            offY = (vh - drawH) / 2f
        }
        val nx = ((pos.x - offX) / drawW.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val ny = ((pos.y - offY) / drawH.coerceAtLeast(1f)).coerceIn(0f, 1f)
        return nx to ny
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Fullscreen interactive touch surface (uses unconsumed events when behind buttons)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("touchpad_surface")
                .pointerInput(mouseMode, sensitivity, invertYAxis, passThrough, remoteWidth, remoteHeight, scaleMode) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = passThrough)
                        val primaryId = firstDown.id
                        var lastPos = firstDown.position
                        var totalMoved = 0f
                        var secondFingerSeen = false
                        cursorActive = true
                        cursorIndicator = firstDown.position

                        if (mouseMode == MouseMode.ABSOLUTE) {
                            val (nx, ny) = mapToRemoteNormalized(firstDown.position, size.width, size.height)
                            onInput(RemoteInputEvent.MouseMoveAbsolute(nx, ny))
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount >= 2) {
                                secondFingerSeen = true
                            }
                            val change = event.changes.firstOrNull { it.id == primaryId } ?: break
                            val dx = change.position.x - lastPos.x
                            val dy = change.position.y - lastPos.y
                            lastPos = change.position
                            totalMoved += hypot(dx, dy)
                            cursorIndicator = change.position

                            if (secondFingerSeen) {
                                if (abs(dy) > 2.5f) {
                                    onInput(RemoteInputEvent.MouseScroll(-dy * 1.4f))
                                }
                            } else if (mouseMode == MouseMode.ABSOLUTE) {
                                val (nx, ny) = mapToRemoteNormalized(change.position, size.width, size.height)
                                onInput(RemoteInputEvent.MouseMoveAbsolute(nx, ny))
                            } else {
                                val adjDy = if (invertYAxis) -dy else dy
                                if (dx != 0f || adjDy != 0f) {
                                    onInput(
                                        RemoteInputEvent.MouseMoveRelative(
                                            dx = dx * sensitivity,
                                            dy = adjDy * sensitivity
                                        )
                                    )
                                }
                            }
                            change.consume()
                            if (!change.pressed) break
                        }

                        cursorActive = false
                        if (totalMoved < 20f) {
                            val btn = if (secondFingerSeen) MouseButton.RIGHT else MouseButton.LEFT
                            onInput(RemoteInputEvent.MouseClick(btn))
                        }
                    }
                }
        )

        // Subtle touch cursor feedback dot
        val indicator = cursorIndicator
        val accentColor = MaterialTheme.colorScheme.primary
        if (indicator != null && cursorActive) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    color = accentColor.copy(alpha = 0.25f),
                    radius = 22f,
                    center = indicator
                )
                drawCircle(
                    color = accentColor.copy(alpha = 0.9f),
                    radius = 10f,
                    center = indicator,
                    style = Stroke(width = 3f)
                )
            }
        }

        if (showButtons) {
            // Bottom-right quick mouse action bar (LMB, RMB, Scroll)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 16.dp)
                    .alpha(opacity),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MouseActionPill(
                        label = "▲",
                        accent = MaterialTheme.colorScheme.onSurfaceVariant,
                        width = 48.dp,
                        onPressChanged = { pressed ->
                            if (pressed) onInput(RemoteInputEvent.MouseScroll(120f))
                        },
                        tag = "mouse_scroll_up"
                    )
                    MouseActionPill(
                        label = "▼",
                        accent = MaterialTheme.colorScheme.onSurfaceVariant,
                        width = 48.dp,
                        onPressChanged = { pressed ->
                            if (pressed) onInput(RemoteInputEvent.MouseScroll(-120f))
                        },
                        tag = "mouse_scroll_down"
                    )
                }

                MouseActionPill(
                    label = "ЛКМ",
                    accent = MaterialTheme.colorScheme.primary,
                    width = 76.dp,
                    onPressChanged = { pressed ->
                        onInput(RemoteInputEvent.MouseButtonState(MouseButton.LEFT, pressed))
                    },
                    tag = "mouse_lmb"
                )
                MouseActionPill(
                    label = "ПКМ",
                    accent = MaterialTheme.colorScheme.tertiary,
                    width = 76.dp,
                    onPressChanged = { pressed ->
                        onInput(RemoteInputEvent.MouseButtonState(MouseButton.RIGHT, pressed))
                    },
                    tag = "mouse_rmb"
                )
            }
        }
    }
}

@Composable
private fun MouseActionPill(
    label: String,
    accent: Color,
    width: androidx.compose.ui.unit.Dp,
    onPressChanged: (Boolean) -> Unit,
    tag: String
) {
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .width(width.coerceAtLeast(48.dp))
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (pressed) accent.copy(alpha = 0.52f) else Color(0xFF0E141D).copy(alpha = 0.72f)
            )
            .border(
                width = 1.4.dp,
                color = accent.copy(alpha = if (pressed) 1f else 0.7f),
                shape = RoundedCornerShape(14.dp)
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
