package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material3.Icon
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
    var cursorIndicator by remember { mutableStateOf<Offset?>(null) }
    var cursorActive by remember { mutableStateOf(false) }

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
                        val primaryId = firstDown.id
                        var lastPos = firstDown.position
                        var totalMoved = 0f
                        var secondFingerSeen = false
                        var prevPinchDist = -1f
                        var prevCentroid: Offset? = null
                        var curZoom = zoomScale
                        var curPanX = panX
                        var curPanY = panY
                        cursorActive = true
                        cursorIndicator = firstDown.position

                        if (mouseMode == MouseMode.ABSOLUTE && curZoom <= 1.01f) {
                            val (nx, ny) = mapToRemoteNormalized(firstDown.position, size.width, size.height)
                            onInput(RemoteInputEvent.MouseMoveAbsolute(nx, ny))
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val activeChanges = event.changes.filter { it.pressed }
                            if (activeChanges.size >= 2) {
                                secondFingerSeen = true
                                val p1 = activeChanges[0].position
                                val p2 = activeChanges[1].position
                                val dist = hypot(p2.x - p1.x, p2.y - p1.y)
                                val centroid = Offset((p1.x + p2.x) / 2f, (p1.y + p2.y) / 2f)

                                if (onZoomPanChange != null && prevPinchDist > 0f && prevCentroid != null) {
                                    val ratio = dist / prevPinchDist
                                    val nextZoom = (curZoom * ratio).coerceIn(1f, 4f)
                                    val deltaC = centroid - prevCentroid!!
                                    // Если щипок заметный — зумим и панорамируем; иначе скролл
                                    if (abs(ratio - 1f) > 0.015f || curZoom > 1.04f) {
                                        val maxPanX = (size.width * (nextZoom - 1f)) / 2f
                                        val maxPanY = (size.height * (nextZoom - 1f)) / 2f
                                        curZoom = nextZoom
                                        curPanX = (curPanX + deltaC.x).coerceIn(-maxPanX, maxPanX)
                                        curPanY = (curPanY + deltaC.y).coerceIn(-maxPanY, maxPanY)
                                        onZoomPanChange(curZoom, curPanX, curPanY)
                                    } else if (abs(deltaC.y) > 2.5f) {
                                        onInput(RemoteInputEvent.MouseScroll(-deltaC.y * 1.4f))
                                    }
                                } else if (prevCentroid != null && abs(centroid.y - prevCentroid!!.y) > 2.5f) {
                                    onInput(RemoteInputEvent.MouseScroll(-(centroid.y - prevCentroid!!.y) * 1.4f))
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

                            if (!secondFingerSeen) {
                                if (mouseMode == MouseMode.ABSOLUTE) {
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
                            }
                            change.consume()
                            if (!change.pressed) break
                        }

                        cursorActive = false
                        if (totalMoved < 20f) {
                            if (secondFingerSeen) {
                                onInput(RemoteInputEvent.MouseClick(MouseButton.RIGHT))
                            } else {
                                if (mouseMode == MouseMode.ABSOLUTE) {
                                    val (nx, ny) = mapToRemoteNormalized(lastPos, size.width, size.height)
                                    onInput(RemoteInputEvent.MouseMoveAbsolute(nx, ny))
                                }
                                onInput(RemoteInputEvent.MouseClick(MouseButton.LEFT))
                            }
                        }
                    }
                }
        )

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

        // Компактные круглые кнопки ЛКМ / ПКМ снизу по центру в стиле StarDesk
        if (showButtons) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
                    .alpha(opacity.coerceAtLeast(0.55f)),
                horizontalArrangement = Arrangement.spacedBy(26.dp),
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
