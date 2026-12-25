package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.ControlMode
import com.example.data.local.CustomButtonItem
import com.example.data.local.CustomControlTemplates
import com.example.data.local.MouseMode
import com.example.data.local.ScaleMode
import com.example.data.local.StreamQuality
import com.example.data.remote.RemoteInputEvent
import com.example.data.remote.RemoteSessionState
import com.example.data.remote.SystemShortcut
import com.example.ui.components.CustomButtonEditorDialog
import com.example.ui.components.CustomControlsOverlay
import com.example.ui.components.GamepadOverlay
import com.example.ui.components.StatusPill
import com.example.ui.components.TouchpadOverlay
import com.example.ui.viewmodel.ActiveSessionUiState

@Composable
fun RemoteStreamScreen(
    state: ActiveSessionUiState,
    onInput: (RemoteInputEvent) -> Unit,
    onResetInputs: () -> Unit,
    onControlModeChange: (ControlMode) -> Unit,
    onToggleEditLayout: () -> Unit,
    onAddCustomButton: (CustomButtonItem) -> Unit,
    onUpdateCustomButton: (CustomButtonItem) -> Unit,
    onMoveCustomButton: (String, Float, Float) -> Unit,
    onDeleteCustomButton: (CustomButtonItem) -> Unit,
    onApplyCustomTemplate: (List<CustomButtonItem>) -> Unit,
    onToggleMouseMode: () -> Unit,
    onCycleScaleMode: () -> Unit,
    onToggleHud: () -> Unit,
    onToggleShortcuts: () -> Unit,
    onOpacityChange: (Float) -> Unit,
    onScaleChange: (Float) -> Unit,
    onQualityChange: (StreamQuality) -> Unit,
    onFpsChange: (Int) -> Unit,
    onRetry: () -> Unit,
    onExit: () -> Unit
) {
    var showAddButtonDialog by remember { mutableStateOf(false) }
    var editingButton by remember { mutableStateOf<CustomButtonItem?>(null) }

    BackHandler {
        if (state.editLayoutMode) {
            onToggleEditLayout()
        } else {
            onExit()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onResetInputs()
        }
    }

    if (showAddButtonDialog) {
        CustomButtonEditorDialog(
            initial = null,
            onDismiss = { showAddButtonDialog = false },
            onSave = { item ->
                onAddCustomButton(item)
                showAddButtonDialog = false
            }
        )
    }

    val targetEdit = editingButton
    if (targetEdit != null) {
        CustomButtonEditorDialog(
            initial = targetEdit,
            onDismiss = { editingButton = null },
            onSave = { updated ->
                onUpdateCustomButton(updated)
                editingButton = null
            },
            onDelete = { toDelete ->
                onDeleteCustomButton(toDelete)
                editingButton = null
            }
        )
    }

    val contentScale = when (state.scaleMode) {
        ScaleMode.FIT -> ContentScale.Fit
        ScaleMode.FILL -> ContentScale.Crop
        ScaleMode.ORIGINAL -> ContentScale.None
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF05070A))
    ) {
        when (val s = state.sessionState) {
            is RemoteSessionState.Streaming -> {
                // Live video frame from real PC host
                if (s.frame != null) {
                    Image(
                        bitmap = s.frame.asImageBitmap(),
                        contentDescription = stringResource(R.string.cd_remote_frame),
                        contentScale = contentScale,
                        filterQuality = FilterQuality.High,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            Text(
                                text = "Ожидание первого кадра от ${s.serverName}…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Active input overlays (background touchpad works everywhere except VIEW_ONLY / edit mode)
                when (state.controlMode) {
                    ControlMode.TOUCHPAD -> {
                        TouchpadOverlay(
                            mouseMode = state.mouseMode,
                            sensitivity = state.mouseSensitivity,
                            invertYAxis = state.preset.invertYAxis,
                            opacity = state.overlayOpacity,
                            showButtons = true,
                            passThrough = false,
                            remoteWidth = s.remoteWidth,
                            remoteHeight = s.remoteHeight,
                            scaleMode = state.scaleMode,
                            onInput = onInput
                        )
                    }
                    ControlMode.GAMEPAD -> {
                        TouchpadOverlay(
                            mouseMode = state.mouseMode,
                            sensitivity = state.mouseSensitivity,
                            invertYAxis = state.preset.invertYAxis,
                            opacity = state.overlayOpacity,
                            showButtons = false,
                            passThrough = true,
                            remoteWidth = s.remoteWidth,
                            remoteHeight = s.remoteHeight,
                            scaleMode = state.scaleMode,
                            onInput = onInput
                        )
                        GamepadOverlay(
                            preset = state.preset,
                            opacity = state.overlayOpacity,
                            scale = state.controlScale,
                            showRightStick = true,
                            onInput = onInput
                        )
                    }
                    ControlMode.HYBRID -> {
                        TouchpadOverlay(
                            mouseMode = state.mouseMode,
                            sensitivity = state.mouseSensitivity,
                            invertYAxis = state.preset.invertYAxis,
                            opacity = state.overlayOpacity,
                            showButtons = false,
                            passThrough = true,
                            remoteWidth = s.remoteWidth,
                            remoteHeight = s.remoteHeight,
                            scaleMode = state.scaleMode,
                            onInput = onInput
                        )
                        GamepadOverlay(
                            preset = state.preset,
                            opacity = state.overlayOpacity,
                            scale = state.controlScale * 0.9f,
                            showRightStick = false,
                            onInput = onInput
                        )
                    }
                    ControlMode.CUSTOM -> {
                        if (!state.editLayoutMode && state.preset.customTouchpadEnabled) {
                            TouchpadOverlay(
                                mouseMode = state.mouseMode,
                                sensitivity = state.mouseSensitivity,
                                invertYAxis = state.preset.invertYAxis,
                                opacity = state.overlayOpacity,
                                showButtons = false,
                                passThrough = true,
                                remoteWidth = s.remoteWidth,
                                remoteHeight = s.remoteHeight,
                                scaleMode = state.scaleMode,
                                onInput = onInput
                            )
                        }
                        CustomControlsOverlay(
                            buttons = state.customButtons,
                            opacity = state.overlayOpacity,
                            scale = state.controlScale,
                            hapticsEnabled = state.preset.hapticsEnabled,
                            editMode = state.editLayoutMode,
                            onInput = onInput,
                            onMoveButton = onMoveCustomButton,
                            onTapEditButton = { editingButton = it }
                        )
                    }
                    ControlMode.VIEW_ONLY -> Unit
                }

                // Floating top telemetry / edit toolbar
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(top = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (state.editLayoutMode) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Color(0xEE0D131C),
                            border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.secondary)
                        ) {
                            Row(
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Перетаскивайте кнопки • Тап — изменить",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = { showAddButtonDialog = true },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = { Text("Кнопка") },
                                    modifier = Modifier.testTag("stream_add_custom_btn")
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = { onApplyCustomTemplate(CustomControlTemplates.wasdMouse()) },
                                    label = { Text("WASD") }
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = { onApplyCustomTemplate(CustomControlTemplates.shooter()) },
                                    label = { Text("Шутер") }
                                )
                                FilterChip(
                                    selected = false,
                                    onClick = { onApplyCustomTemplate(CustomControlTemplates.racing()) },
                                    label = { Text("Гонки") }
                                )
                                Button(
                                    onClick = onToggleEditLayout,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondary,
                                        contentColor = MaterialTheme.colorScheme.onSecondary
                                    ),
                                    modifier = Modifier.testTag("stream_done_edit_layout")
                                ) {
                                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Готово")
                                }
                            }
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Color(0xCC0A0E14),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 14.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                val pingColor = when {
                                    s.latencyMs in 1..25 -> MaterialTheme.colorScheme.secondary
                                    s.latencyMs in 26..60 -> Color(0xFFFFCA28)
                                    s.latencyMs > 60 -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Text(
                                    text = "${s.fps} FPS",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = if (s.latencyMs > 0) "${s.latencyMs} мс" else "— мс",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = pingColor
                                )
                                Text(
                                    text = state.controlMode.displayName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                IconButton(
                                    onClick = onToggleHud,
                                    modifier = Modifier.testTag("stream_toggle_hud_button")
                                ) {
                                    Icon(
                                        imageVector = if (state.hudExpanded) Icons.Rounded.Close else Icons.Rounded.Tune,
                                        contentDescription = stringResource(R.string.cd_toggle_hud),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Expanded HUD settings strip
                    AnimatedVisibility(
                        visible = state.hudExpanded && !state.editLayoutMode,
                        enter = fadeIn() + slideInVertically { -it / 2 },
                        exit = fadeOut() + slideOutVertically { -it / 2 }
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = Color(0xEE0D131C),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ControlMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = state.controlMode == mode,
                                            onClick = { onControlModeChange(mode) },
                                            label = { Text(mode.displayName) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                                selectedLabelColor = MaterialTheme.colorScheme.primary
                                            ),
                                            modifier = Modifier.testTag("stream_mode_${mode.name.lowercase()}")
                                        )
                                    }

                                    FilterChip(
                                        selected = false,
                                        onClick = onToggleEditLayout,
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.Edit,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text("Макет") },
                                        modifier = Modifier.testTag("stream_edit_layout_button")
                                    )

                                    FilterChip(
                                        selected = state.mouseMode == MouseMode.RELATIVE,
                                        onClick = onToggleMouseMode,
                                        label = {
                                            Text(
                                                if (state.mouseMode == MouseMode.RELATIVE) "Мышь: FPS" else "Мышь: Абс."
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.tertiary
                                        ),
                                        modifier = Modifier.testTag("stream_mouse_mode_button")
                                    )

                                    FilterChip(
                                        selected = false,
                                        onClick = onCycleScaleMode,
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.AspectRatio,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text(state.scaleMode.displayName) }
                                    )

                                    FilterChip(
                                        selected = state.showShortcutsBar,
                                        onClick = onToggleShortcuts,
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.Keyboard,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text("Клавиши") },
                                        modifier = Modifier.testTag("stream_shortcuts_toggle")
                                    )

                                    Button(
                                        onClick = onExit,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.errorContainer,
                                            contentColor = MaterialTheme.colorScheme.error
                                        ),
                                        modifier = Modifier.testTag("stream_disconnect_button")
                                    ) {
                                        Text(stringResource(R.string.action_disconnect))
                                    }
                                }

                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    StreamQuality.entries.forEach { q ->
                                        FilterChip(
                                            selected = state.quality == q,
                                            onClick = { onQualityChange(q) },
                                            label = { Text(q.displayName) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                                selectedLabelColor = MaterialTheme.colorScheme.secondary
                                            )
                                        )
                                    }
                                    listOf(30, 60, 90, 120).forEach { fps ->
                                        FilterChip(
                                            selected = state.targetFps == fps,
                                            onClick = { onFpsChange(fps) },
                                            label = { Text("$fps FPS") }
                                        )
                                    }
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = "Прозр. ${(state.overlayOpacity * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Slider(
                                        value = state.overlayOpacity,
                                        onValueChange = onOpacityChange,
                                        valueRange = 0.25f..1.0f,
                                        modifier = Modifier.width(120.dp),
                                        colors = SliderDefaults.colors(
                                            thumbColor = MaterialTheme.colorScheme.primary,
                                            activeTrackColor = MaterialTheme.colorScheme.primary
                                        )
                                    )
                                    Text(
                                        text = "Разм. ${(state.controlScale * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Slider(
                                        value = state.controlScale,
                                        onValueChange = onScaleChange,
                                        valueRange = 0.7f..1.3f,
                                        modifier = Modifier.width(120.dp),
                                        colors = SliderDefaults.colors(
                                            thumbColor = MaterialTheme.colorScheme.secondary,
                                            activeTrackColor = MaterialTheme.colorScheme.secondary
                                        )
                                    )
                                }
                            }
                        }
                    }

                    // Quick system shortcuts bar
                    AnimatedVisibility(visible = state.showShortcutsBar && !state.editLayoutMode) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xE00D131C),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Row(
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                SystemShortcut.entries.forEach { shortcut ->
                                    FilterChip(
                                        selected = false,
                                        onClick = { onInput(RemoteInputEvent.ShortcutCombo(shortcut)) },
                                        label = { Text(shortcut.label) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            is RemoteSessionState.Connecting, is RemoteSessionState.Authenticating -> {
                val label = when (s) {
                    is RemoteSessionState.Connecting -> "Подключение к ${s.target}…"
                    is RemoteSessionState.Authenticating -> "Авторизация (${s.protocolLabel})…"
                    else -> ""
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = state.profile?.name ?: "PulseDeck",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        OutlinedButton(
                            onClick = onExit,
                            modifier = Modifier.testTag("connecting_cancel_button")
                        ) {
                            Text(stringResource(R.string.action_cancel))
                        }
                    }
                }
            }

            is RemoteSessionState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(0.88f)
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(44.dp)
                            )
                            Text(
                                text = s.title,
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                            StatusPill(
                                label = state.profile?.displayAddress ?: "",
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = s.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedButton(
                                    onClick = onExit,
                                    modifier = Modifier.testTag("error_exit_button")
                                ) {
                                    Text(stringResource(R.string.action_disconnect))
                                }
                                Button(
                                    onClick = onRetry,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier.testTag("error_retry_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.action_retry))
                                }
                            }
                        }
                    }
                }
            }

            RemoteSessionState.Disconnected -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Сессия завершена",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
