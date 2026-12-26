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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    zoomScale: Float = 1f,
    panX: Float = 0f,
    panY: Float = 0f,
    onZoomPanChange: ((Float, Float, Float) -> Unit)? = null,
    onInput: (RemoteInputEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    var cursorIndicator by remember { mutableStateOf<Offset?>(null) }
    var virtualCursorPos by remember { mutableStateOf<Offset?>(null) }
    var cursorActive by remember { mutableStateOf(false) }
    var dragHolding by remember { mutableStateOf(false) }
    var lastSingleTapUpMs by remember { mutableLongStateOf(0L) }
    var lastSingleTapPos by remember { mutableStateOf(Offset.Zero) }

    fun mapToRemoteNormalized(pos: Offset, viewW: Int, viewH: Int): Pair<Float, Float> {
        val vw = viewW.coerceAtLeast(1).toFloat()
        val vh = viewH.coerceAtLeast(1).toFloat()
        // Учёт масштабирования (pinch-to-zoom) и сдвига вокруг центра экрана
        val cx = vw / 2f
        val cy = vh / 2f
        val unzoomedX = ((pos.x - cx - panX) / zoomScale.coerceAtLeast(1f)) + cx
        val unzoomedY = ((pos.y - cy - panY) / zoomScale.coerceAtLeast(1f)) + cy

        if (scaleMode != ScaleMode.FIT || remoteWidth <= 0 || remoteHeight <= 0) {
            return (unzoomedX / vw).coerceIn(0f, 1f) to (unzoomedY / vh).coerceIn(0f, 1f)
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
        val nx = ((unzoomedX - offX) / drawW.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val ny = ((unzoomedY - offY) / drawH.coerceAtLeast(1f)).coerceIn(0f, 1f)
        return nx to ny
    }

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("touchpad_surface")
                .pointerInput(
                    mouseMode,
                    sensitivity,
                    invertYAxis,
                    passThrough,
                    remoteWidth,
                    remoteHeight,
                    scaleMode,
                    zoomScale,
                    panX,
                    panY
                ) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = passThrough)
                        val downTimeMs = firstDown.uptimeMillis
                        val primaryId = firstDown.id
                        var lastPos = firstDown.position
                        var totalMoved = 0f
                        var secondFingerSeen = false
                        var longPressRightFired = false
                        var isDoubleTapDrag = false
                        var prevPinchDist = -1f
                        var prevCentroid: Offset? = null
                        var curZoom = zoomScale
                        var curPanX = panX
                        var curPanY = panY
                        cursorActive = true
                        cursorIndicator = firstDown.position

                        if (mouseMode == MouseMode.RELATIVE && virtualCursorPos == null) {
                            virtualCursorPos = Offset(size.width / 2f, size.height / 2f)
                        }

                        // Двойной тап и удержание -> захват ЛКМ (перетаскивание окон / файлов как в StarDesk)
                        val sinceLastTap = downTimeMs - lastSingleTapUpMs
                        val distFromLastTap = hypot(
                            firstDown.position.x - lastSingleTapPos.x,
                            firstDown.position.y - lastSingleTapPos.y
                        )
                        if (sinceLastTap in 1L..320L && distFromLastTap < 72f) {
                            isDoubleTapDrag = true
                            dragHolding = true
                            lastSingleTapUpMs = 0L
                            if (mouseMode == MouseMode.ABSOLUTE && curZoom <= 1.01f) {
                                val (nx, ny) = mapToRemoteNormalized(firstDown.position, size.width, size.height)
                                onInput(RemoteInputEvent.MouseMoveAbsolute(nx, ny))
                            }
                            onInput(RemoteInputEvent.MouseButtonState(MouseButton.LEFT, true))
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        } else if (mouseMode == MouseMode.ABSOLUTE && curZoom <= 1.01f) {
                            val (nx, ny) = mapToRemoteNormalized(firstDown.position, size.width, size.height)
                            onInput(RemoteInputEvent.MouseMoveAbsolute(nx, ny))
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val activeChanges = event.changes.filter { it.pressed }
                            if (activeChanges.size >= 2) {
                                secondFingerSeen = true
                                if (isDoubleTapDrag) {
                                    isDoubleTapDrag = false
                                    dragHolding = false
                                    onInput(RemoteInputEvent.MouseButtonState(MouseButton.LEFT, false))
                                }
                                val p1 = activeChanges[0].position
                                val p2 = activeChanges[1].position
                                val dist = hypot(p2.x - p1.x, p2.y - p1.y)
                                val centroid = Offset((p1.x + p2.x) / 2f, (p1.y + p2.y) / 2f)

                                if (onZoomPanChange != null && prevPinchDist > 0f && prevCentroid != null) {
                                    val ratio = dist / prevPinchDist
                                    val nextZoom = (curZoom * ratio).coerceIn(1f, 4f)
                                    val deltaC = centroid - prevCentroid!!
                                    // Если щипок заметный — зумим и панорамируем; иначе плавная прокрутка колесом
                                    if (abs(ratio - 1f) > 0.015f || curZoom > 1.04f) {
                                        val maxPanX = (size.width * (nextZoom - 1f)) / 2f
                                        val maxPanY = (size.height * (nextZoom - 1f)) / 2f
                                        curZoom = nextZoom
                                        curPanX = (curPanX + deltaC.x).coerceIn(-maxPanX, maxPanX)
                                        curPanY = (curPanY + deltaC.y).coerceIn(-maxPanY, maxPanY)
                                        onZoomPanChange(curZoom, curPanX, curPanY)
                                    } else if (abs(deltaC.y) > 2.0f) {
                                        onInput(RemoteInputEvent.MouseScroll(-deltaC.y * 1.8f))
                                    }
                                } else if (prevCentroid != null && abs(centroid.y - prevCentroid!!.y) > 2.0f) {
                                    onInput(RemoteInputEvent.MouseScroll(-(centroid.y - prevCentroid!!.y) * 1.8f))
                                }

                                prevPinchDist = dist
                                prevCentroid = centroid
                                activeChanges.forEach { it.consume() }
                                continue
                            } else {
                                prevPinchDist = -1f
                                prevCentroid = null
                            }

                            val change = event.changes.firstOrNull { it.id == primaryId } ?: break
                            val dx = change.position.x - lastPos.x
                            val dy = change.position.y - lastPos.y
                            lastPos = change.position
                            totalMoved += hypot(dx, dy)
                            cursorIndicator = change.position

                            // Долгое нажатие без движения (~420 мс) = ПКМ с тактильной отдачей
                            if (!secondFingerSeen && !isDoubleTapDrag && !longPressRightFired &&
                                totalMoved < 16f && (change.uptimeMillis - downTimeMs) >= 420L
                            ) {
                                longPressRightFired = true
                                if (mouseMode == MouseMode.ABSOLUTE) {
                                    val (nx, ny) = mapToRemoteNormalized(change.position, size.width, size.height)
                                    onInput(RemoteInputEvent.MouseMoveAbsolute(nx, ny))
                                }
                                onInput(RemoteInputEvent.MouseClick(MouseButton.RIGHT))
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }

                            if (!secondFingerSeen && !longPressRightFired) {
                                if (mouseMode == MouseMode.ABSOLUTE) {
                                    val (nx, ny) = mapToRemoteNormalized(change.position, size.width, size.height)
                                    onInput(RemoteInputEvent.MouseMoveAbsolute(nx, ny))
                                } else {
                                    val adjDy = if (invertYAxis) -dy else dy
                                    if (dx != 0f || adjDy != 0f) {
                                        val sdx = dx * sensitivity
                                        val sdy = adjDy * sensitivity
                                        val cur = virtualCursorPos ?: Offset(size.width / 2f, size.height / 2f)
                                        virtualCursorPos = Offset(
                                            (cur.x + sdx).coerceIn(0f, size.width.toFloat()),
                                            (cur.y + sdy).coerceIn(0f, size.height.toFloat())
                                        )
                                        onInput(
                                            RemoteInputEvent.MouseMoveRelative(
                                                dx = sdx,
                                                dy = sdy
                                            )
                                        )
                                    }
                                }
                            }
                            change.consume()
                            if (!change.pressed) break
                        }

                        if (isDoubleTapDrag) {
                            dragHolding = false
                            onInput(RemoteInputEvent.MouseButtonState(MouseButton.LEFT, false))
                        }

                        cursorActive = false
                        if (totalMoved < 20f && !longPressRightFired && !isDoubleTapDrag) {
                            if (secondFingerSeen) {
                                onInput(RemoteInputEvent.MouseClick(MouseButton.RIGHT))
                                lastSingleTapUpMs = 0L
                            } else {
                                if (mouseMode == MouseMode.ABSOLUTE) {
                                    val (nx, ny) = mapToRemoteNormalized(lastPos, size.width, size.height)
                                    onInput(RemoteInputEvent.MouseMoveAbsolute(nx, ny))
                                }
                                onInput(RemoteInputEvent.MouseClick(MouseButton.LEFT))
                                lastSingleTapUpMs = System.currentTimeMillis()
                                lastSingleTapPos = lastPos
                            }
                        }
                    }
                }
        )

        val indicator = cursorIndicator
        val vCursor = virtualCursorPos
        val accentColor = MaterialTheme.colorScheme.primary
        val dragAccent = MaterialTheme.colorScheme.secondary

        // Плавный виртуальный курсор-стрелка в режиме трекпада (как в StarDesk)
        if (mouseMode == MouseMode.RELATIVE && vCursor != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val tip = vCursor
                val arrow = Path().apply {
                    moveTo(tip.x, tip.y)
                    lineTo(tip.x, tip.y + 26f)
                    lineTo(tip.x + 7f, tip.y + 20f)
                    lineTo(tip.x + 12f, tip.y + 30f)
                    lineTo(tip.x + 16f, tip.y + 28f)
                    lineTo(tip.x + 11f, tip.y + 18f)
                    lineTo(tip.x + 19f, tip.y + 18f)
                    close()
                }
                if (dragHolding || cursorActive) {
                    drawCircle(
                        color = (if (dragHolding) dragAccent else accentColor).copy(alpha = 0.25f),
                        radius = if (dragHolding) 24f else 16f,
                        center = tip
                    )
                }
                drawPath(path = arrow, color = Color.White, style = Fill)
                drawPath(
                    path = arrow,
                    color = if (dragHolding) dragAccent else accentColor,
                    style = Stroke(width = 2.6f)
                )
            }
        } else if (indicator != null && cursorActive) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val ringColor = if (dragHolding) dragAccent else accentColor
                drawCircle(
                    color = ringColor.copy(alpha = 0.25f),
                    radius = if (dragHolding) 26f else 22f,
                    center = indicator
                )
                drawCircle(
                    color = ringColor.copy(alpha = 0.92f),
                    radius = 10f,
                    center = indicator,
                    style = Stroke(width = 3f)
                )
            }
        }

        // Компактные кнопки ЛКМ / Колесо / ПКМ снизу по центру в стиле StarDesk
        if (showButtons) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
                    .alpha(opacity.coerceAtLeast(0.55f)),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularMouseButton(
                    label = "Л",
                    accent = MaterialTheme.colorScheme.primary,
                    tag = "mouse_lmb",
                    onPressChanged = { pressed ->
                        onInput(RemoteInputEvent.MouseButtonState(MouseButton.LEFT, pressed))
                    }
                )
                MiddleScrollPill(
                    accent = MaterialTheme.colorScheme.secondary,
                    onScroll = { dy ->
                        onInput(RemoteInputEvent.MouseScroll(dy))
                    },
                    onMiddleClick = {
                        onInput(RemoteInputEvent.MouseClick(MouseButton.MIDDLE))
                    }
                )
                CircularMouseButton(
                    label = "П",
                    accent = MaterialTheme.colorScheme.tertiary,
                    tag = "mouse_rmb",
                    onPressChanged = { pressed ->
                        onInput(RemoteInputEvent.MouseButtonState(MouseButton.RIGHT, pressed))
                    }
                )
            }
        }
    }
}

@Composable
private fun MiddleScrollPill(
    accent: Color,
    onScroll: (Float) -> Unit,
    onMiddleClick: () -> Unit
) {
    var active by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .width(48.dp)
            .height(54.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(
                if (active) accent.copy(alpha = 0.45f) else Color(0xFF1E242E).copy(alpha = 0.78f)
            )
            .border(
                width = 1.2.dp,
                color = if (active) accent else Color.White.copy(alpha = 0.24f),
                shape = RoundedCornerShape(24.dp)
            )
            .testTag("mouse_scroll_pill")
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val id = down.id
                    var lastY = down.position.y
                    var moved = 0f
                    active = true
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == id } ?: break
                        val dy = change.position.y - lastY
                        lastY = change.position.y
                        moved += abs(dy)
                        if (abs(dy) > 1.2f) {
                            onScroll(-dy * 4.5f)
                        }
                        change.consume()
                        if (!change.pressed) break
                    }
                    active = false
                    if (moved < 10f) {
                        onMiddleClick()
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowUp,
                contentDescription = "Прокрутка вверх",
                tint = if (active) Color(0xFF0A0E14) else accent,
                modifier = Modifier.size(16.dp)
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "Прокрутка вниз",
                tint = if (active) Color(0xFF0A0E14) else accent,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun CircularMouseButton(
    label: String,
    accent: Color,
    tag: String,
    onPressChanged: (Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .size(50.dp)
            .clip(CircleShape)
            .background(
                if (pressed) accent.copy(alpha = 0.55f) else Color(0xFF1E242E).copy(alpha = 0.78f)
            )
            .border(
                width = 1.2.dp,
                color = if (pressed) accent else Color.White.copy(alpha = 0.24f),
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
        Icon(
            imageVector = Icons.Rounded.Mouse,
            contentDescription = if (label == "Л") "Левая кнопка мыши" else "Правая кнопка мыши",
            tint = if (pressed) Color(0xFF0A0E14) else Color.White.copy(alpha = 0.88f),
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            color = if (pressed) Color(0xFF0A0E14) else accent,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 5.dp)
        )
    }
}
