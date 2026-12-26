package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.ControlMode
import com.example.data.local.CustomButtonItem
import com.example.data.local.CustomControlTemplates
import com.example.data.local.ScaleMode
import com.example.data.local.StreamQuality
import com.example.data.remote.RemoteInputEvent
import com.example.data.remote.RemoteSessionState
import com.example.data.remote.RemoteSystemAction
import com.example.data.remote.SystemShortcut
import com.example.ui.components.CustomButtonEditorDialog
import com.example.ui.components.CustomControlsOverlay
import com.example.ui.components.GamepadOverlay
import com.example.ui.components.StatusPill
import com.example.ui.components.StreamToolsDrawer
import com.example.ui.components.TouchpadOverlay
import com.example.data.remote.StreamTelemetry
import com.example.data.remote.TransportMode
import com.example.data.remote.VideoCodecMode
import com.example.ui.viewmodel.ActiveSessionUiState
import com.example.ui.viewmodel.ToolsDrawerTab
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

@Composable
fun RemoteStreamScreen(
    state: ActiveSessionUiState,
    telemetryFlow: StateFlow<StreamTelemetry>,
    isInPip: Boolean = false,
    onAttachVideoSurface: (Surface?) -> Unit,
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
    onSetScaleMode: (ScaleMode) -> Unit,
    onSetZoomPan: (Float, Float, Float) -> Unit,
    onResetZoom: () -> Unit,
    onSetDrawerOpen: (Boolean, ToolsDrawerTab?) -> Unit,
    onSelectDrawerTab: (ToolsDrawerTab) -> Unit,
    onToggleShortcuts: () -> Unit,
    onOpacityChange: (Float) -> Unit,
    onScaleChange: (Float) -> Unit,
    onQualityChange: (StreamQuality) -> Unit,
    onCustomParamsChange: (Int, Int) -> Unit,
    onFpsChange: (Int) -> Unit,
    onTrueColorChange: (Boolean) -> Unit,
    onCodecModeChange: (VideoCodecMode) -> Unit,
    onTransportModeChange: (TransportMode) -> Unit,
    onBitrateChange: (Int) -> Unit,
    onRequestIdr: () -> Unit,
    onApplyGameMode: () -> Unit,
    onApplyBudgetMode: () -> Unit,
    onAdaptiveAntiOcclusionChange: (Boolean) -> Unit,
    onSwitchMonitor: (Int) -> Unit,
    onSetResolution: (Int, Int) -> Unit,
    onRestoreResolution: () -> Unit,
    onEnterMiniWindow: () -> Unit,
    onSendUnicodeText: (String) -> Unit,
    onSendChat: (String) -> Unit,
    onToggleAudio: (Boolean) -> Unit,
    onAudioVolumeChange: (Float) -> Unit,
    onTogglePrivacy: (Boolean) -> Unit,
    onToggleInputLock: (Boolean) -> Unit,
    onCopyFromPc: () -> Unit,
    onPasteToPc: () -> Unit,
    onRefreshFiles: () -> Unit,
    onPickUploadFile: () -> Unit,
    onDownloadFile: (String) -> Unit,
    onSystemAction: (RemoteSystemAction) -> Unit,
    onConfirmSystemAction: () -> Unit,
    onDismissSystemConfirm: () -> Unit,
    onClearNotice: () -> Unit,
    onRetry: () -> Unit,
    onExit: () -> Unit
) {
    var showAddButtonDialog by remember { mutableStateOf(false) }
    var editingButton by remember { mutableStateOf<CustomButtonItem?>(null) }
    var showUnicodeDialog by remember { mutableStateOf(false) }
    var unicodeDraft by remember { mutableStateOf("") }

    BackHandler {
        when {
            state.drawerOpen -> onSetDrawerOpen(false, null)
            state.editLayoutMode -> onToggleEditLayout()
            else -> onExit()
        }
    }

    DisposableEffect(Unit) {
        onDispose { onResetInputs() }
    }

    LaunchedEffect(state.noticeText) {
        if (state.noticeText != null) {
            delay(2600L)
            onClearNotice()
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

    if (showUnicodeDialog && !isInPip) {
        AlertDialog(
            onDismissRequest = { showUnicodeDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Ввод текста на ПК") },
            text = {
                OutlinedTextField(
                    value = unicodeDraft,
                    onValueChange = { unicodeDraft = it },
                    placeholder = { Text("Русский, английский, ссылки…") },
                    singleLine = false,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("unicode_text_input")
                )
            },
            dismissButton = {
                TextButton(onClick = { showUnicodeDialog = false }) { Text("Отмена") }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (unicodeDraft.isNotEmpty()) {
                            onSendUnicodeText(unicodeDraft)
                            unicodeDraft = ""
                        }
                        showUnicodeDialog = false
                    },
                    modifier = Modifier.testTag("unicode_text_send")
                ) {
                    Text("Вставить на ПК")
                }
            }
        )
    }

    val pendingSys = state.confirmSystemAction
    if (pendingSys != null && !isInPip) {
        AlertDialog(
            onDismissRequest = onDismissSystemConfirm,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Подтвердите действие") },
            text = {
                Text("Вы действительно хотите выполнить команду «${pendingSys.label}» на удалённом ПК?")
            },
            dismissButton = {
                TextButton(onClick = onDismissSystemConfirm) { Text("Отмена") }
            },
            confirmButton = {
                Button(
                    onClick = onConfirmSystemAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = Color.White
                    )
                ) {
                    Text("Подтвердить")
                }
            }
        )
    }

    val contentScale = when (state.scaleMode) {
        ScaleMode.FIT -> ContentScale.Fit
        ScaleMode.FILL -> ContentScale.Crop
        ScaleMode.ORIGINAL -> ContentScale.None
    }

    val insetModifier = if (state.adaptiveAntiOcclusion && !isInPip) {
        Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF05070A))
    ) {
        when (val s = state.sessionState) {
            is RemoteSessionState.Streaming -> {
                Row(modifier = Modifier.fillMaxSize()) {
                    // Основная область видео (в стиле StarDesk: справа аккуратная панель быстрого доступа)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .then(insetModifier)
                            .clipToBounds()
                    ) {
                        if (s.isH264Active) {
                            H264TextureSurface(
                                remoteWidth = s.remoteWidth,
                                remoteHeight = s.remoteHeight,
                                scaleMode = state.scaleMode,
                                zoomScale = state.zoomScale,
                                panX = state.panX,
                                panY = state.panY,
                                onAttachSurface = onAttachVideoSurface
                            )
                        } else if (s.frame != null) {
                            JpegFrameView(
                                bitmap = s.frame,
                                contentScale = contentScale,
                                zoomScale = state.zoomScale,
                                panX = state.panX,
                                panY = state.panY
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

                        if (!isInPip) {
                            // Слои управления (мышь + зум + геймпад + свой макет)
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
                                        zoomScale = state.zoomScale,
                                        panX = state.panX,
                                        panY = state.panY,
                                        onZoomPanChange = onSetZoomPan,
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
                                        zoomScale = state.zoomScale,
                                        panX = state.panX,
                                        panY = state.panY,
                                        onZoomPanChange = onSetZoomPan,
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
                                        zoomScale = state.zoomScale,
                                        panX = state.panX,
                                        panY = state.panY,
                                        onZoomPanChange = onSetZoomPan,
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
                                            zoomScale = state.zoomScale,
                                            panX = state.panX,
                                            panY = state.panY,
                                            onZoomPanChange = onSetZoomPan,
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

                            // Изолированная телеметрия слева сверху (обновляется 4 раза/сек без перерисовки видео и стиков)
                            StreamTelemetryOverlay(
                                telemetryFlow = telemetryFlow,
                                qualityLabel = state.quality.shortLabel,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(start = 8.dp, top = 6.dp)
                            )

                            // Панель редактирования своего макета
                            if (state.editLayoutMode) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = Color(0xEE0D131C),
                                    border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.secondary),
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = 6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .horizontalScroll(rememberScrollState())
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "Перетащите кнопки • Тап — изменить",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                        FilterChip(
                                            selected = false,
                                            onClick = { showAddButtonDialog = true },
                                            leadingIcon = {
                                                Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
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
                                            Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Готово")
                                        }
                                    }
                                }
                            }

                            // Закреплённая панель быстрых клавиш
                            androidx.compose.animation.AnimatedVisibility(
                                visible = state.showShortcutsBar && !state.editLayoutMode,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 6.dp)
                            ) {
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

                            // Всплывающее уведомление о статусе команды / файла / чата
                            androidx.compose.animation.AnimatedVisibility(
                                visible = state.noticeText != null,
                                enter = fadeIn(),
                                exit = fadeOut(),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 78.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = Color(0xE6141B26),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                                ) {
                                    Text(
                                        text = state.noticeText ?: "",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Правая вертикальная панель быстрого доступа в стиле StarDesk
                    if (!isInPip && !state.editLayoutMode) {
                        Column(
                            modifier = Modifier
                                .fillMaxHeight()
                                .width(60.dp)
                                .background(Color(0xE00B0E14))
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceEvenly
                        ) {
                            SidebarRailAction(
                                icon = Icons.Rounded.Tune,
                                label = "Панель",
                                badgeCount = state.unreadChatCount,
                                onClick = { onSetDrawerOpen(true, null) },
                                tag = "stream_rail_panel"
                            )
                            SidebarRailAction(
                                icon = Icons.Rounded.Keyboard,
                                label = "Текст",
                                onClick = { showUnicodeDialog = true },
                                tag = "stream_rail_keyboard"
                            )
                            SidebarRailAction(
                                icon = Icons.Rounded.DesktopWindows,
                                label = "Стол",
                                onClick = { onSystemAction(RemoteSystemAction.MINIMIZE_ALL) },
                                tag = "stream_rail_desktop"
                            )
                            SidebarRailAction(
                                icon = Icons.Rounded.GridView,
                                label = "Окна",
                                onClick = { onSystemAction(RemoteSystemAction.ALT_TAB) },
                                tag = "stream_rail_windows"
                            )
                        }
                    }
                }

                // Выдвижная шторка с инструментами справа
                if (!isInPip) {
                    StreamToolsDrawer(
                        visible = state.drawerOpen,
                        state = state,
                        remoteWidth = s.remoteWidth,
                        remoteHeight = s.remoteHeight,
                        onClose = { onSetDrawerOpen(false, null) },
                        onSelectTab = onSelectDrawerTab,
                        onFpsChange = onFpsChange,
                        onQualityChange = onQualityChange,
                        onCustomParamsChange = onCustomParamsChange,
                        onTrueColorChange = onTrueColorChange,
                        onCodecModeChange = onCodecModeChange,
                        onTransportModeChange = onTransportModeChange,
                        onBitrateChange = onBitrateChange,
                        onRequestIdr = onRequestIdr,
                        onApplyGameMode = onApplyGameMode,
                        onApplyBudgetMode = onApplyBudgetMode,
                        onSwitchMonitor = onSwitchMonitor,
                        onSetResolution = onSetResolution,
                        onRestoreResolution = onRestoreResolution,
                        onScaleModeChange = onSetScaleMode,
                        onAdaptiveAntiOcclusionChange = onAdaptiveAntiOcclusionChange,
                        onEnterMiniWindow = onEnterMiniWindow,
                        onControlModeChange = onControlModeChange,
                        onToggleEditLayout = onToggleEditLayout,
                        onToggleMouseMode = onToggleMouseMode,
                        onResetZoom = onResetZoom,
                        onToggleShortcuts = onToggleShortcuts,
                        onOpacityChange = onOpacityChange,
                        onScaleChange = onScaleChange,
                        onInput = onInput,
                        onOpenUnicodeInput = {
                            onSetDrawerOpen(false, null)
                            showUnicodeDialog = true
                        },
                        onSendChat = onSendChat,
                        onToggleAudio = onToggleAudio,
                        onAudioVolumeChange = onAudioVolumeChange,
                        onTogglePrivacy = onTogglePrivacy,
                        onToggleInputLock = onToggleInputLock,
                        onCopyFromPc = onCopyFromPc,
                        onPasteToPc = onPasteToPc,
                        onRefreshFiles = onRefreshFiles,
                        onPickUploadFile = onPickUploadFile,
                        onDownloadFile = onDownloadFile,
                        onSystemAction = onSystemAction,
                        onDisconnect = onExit
                    )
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
                        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(0.92f)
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
                                    Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(18.dp))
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

@Composable
private fun JpegFrameView(
    bitmap: Bitmap,
    contentScale: ContentScale,
    zoomScale: Float,
    panX: Float,
    panY: Float
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    Image(
        bitmap = imageBitmap,
        contentDescription = stringResource(R.string.cd_remote_frame),
        contentScale = contentScale,
        filterQuality = FilterQuality.Low,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer(
                scaleX = zoomScale,
                scaleY = zoomScale,
                translationX = panX,
                translationY = panY
            )
    )
}

@Composable
private fun H264TextureSurface(
    remoteWidth: Int,
    remoteHeight: Int,
    scaleMode: ScaleMode,
    zoomScale: Float,
    panX: Float,
    panY: Float,
    onAttachSurface: (Surface?) -> Unit
) {
    DisposableEffect(Unit) {
        onDispose {
            onAttachSurface(null)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
        contentAlignment = Alignment.Center
    ) {
        val aspect = (remoteWidth.toFloat() / remoteHeight.coerceAtLeast(1).toFloat()).coerceIn(0.4f, 4f)
        val boxW = maxWidth
        val boxH = maxHeight
        val boxAspect = if (boxH.value > 0f) boxW.value / boxH.value else aspect
        val safeZoom = zoomScale.coerceIn(1f, 4f)
        val viewMod = when (scaleMode) {
            ScaleMode.FIT -> {
                if (boxAspect > aspect) {
                    Modifier.height(boxH * safeZoom).width(boxH * aspect * safeZoom)
                } else {
                    Modifier.width(boxW * safeZoom).height((boxW / aspect) * safeZoom)
                }
            }
            ScaleMode.FILL -> {
                if (boxAspect > aspect) {
                    Modifier.width(boxW * safeZoom).height((boxW / aspect) * safeZoom)
                } else {
                    Modifier.height(boxH * safeZoom).width(boxH * aspect * safeZoom)
                }
            }
            ScaleMode.ORIGINAL -> Modifier.fillMaxSize()
        }.offset { IntOffset(panX.roundToInt(), panY.roundToInt()) }

        // Zero-copy SurfaceView renders directly through Hardware Composer (major FPS win on budget GPUs)
        AndroidView(
            modifier = viewMod.testTag("h264_video_surface"),
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.setFormat(PixelFormat.OPAQUE)
                    setZOrderOnTop(false)
                    setZOrderMediaOverlay(false)
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            val s = holder.surface
                            if (s != null && s.isValid) {
                                onAttachSurface(s)
                            }
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            val s = holder.surface
                            if (s != null && s.isValid) {
                                onAttachSurface(s)
                            }
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            onAttachSurface(null)
                        }
                    })
                }
            }
        )
    }
}

@Composable
private fun StreamTelemetryOverlay(
    telemetryFlow: StateFlow<StreamTelemetry>,
    qualityLabel: String,
    modifier: Modifier = Modifier
) {
    val t by telemetryFlow.collectAsStateWithLifecycle()
    val pingText = if (t.latencyMs > 0) "${t.latencyMs} мс" else "— мс"
    val pingColor = when {
        t.latencyMs in 1..25 -> MaterialTheme.colorScheme.secondary
        t.latencyMs in 26..50 -> Color(0xFFFFCA28)
        t.latencyMs > 50 -> MaterialTheme.colorScheme.error
        else -> Color.White.copy(alpha = 0.72f)
    }
    val lossColor = if (t.lossPercent > 0.5f) Color(0xFFFFCA28) else Color.White.copy(alpha = 0.72f)
    val mbpsText = String.format("%.1f Мбит/с", t.bitrateMbps)
    val lossText = String.format("%.1f%% loss", t.lossPercent)
    val timingText = if (t.frameEncodeMs > 0) {
        "enc ${t.frameEncodeMs} / dec ${t.frameDecodeMs} ms"
    } else {
        "${t.frameDecodeMs} ms dec"
    }

    Column(
        modifier = modifier
            .background(Color(0x88000000), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp)
            .testTag("stream_telemetry_overlay"),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        TelemetryLine("${t.fps} fps", MaterialTheme.colorScheme.primary)
        TelemetryLine("${t.codecLabel} • ${t.transportLabel}", Color.White.copy(alpha = 0.90f))
        TelemetryLine(mbpsText, Color.White.copy(alpha = 0.84f))
        TelemetryLine(pingText, pingColor)
        TelemetryLine(timingText, Color.White.copy(alpha = 0.76f))
        TelemetryLine(lossText, lossColor)
        TelemetryLine("$qualityLabel • ${t.networkLabel}", Color.White.copy(alpha = 0.72f))
    }
}

@Composable
private fun TelemetryLine(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        lineHeight = 12.sp,
        maxLines = 1
    )
}

@Composable
private fun SidebarRailAction(
    icon: ImageVector,
    label: String,
    badgeCount: Int = 0,
    onClick: () -> Unit,
    tag: String
) {
    Box(
        modifier = Modifier
            .size(width = 56.dp, height = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Box {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(21.dp)
                )
                if (badgeCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error)
                    )
                }
            }
            Text(
                text = label,
                fontSize = 9.sp,
                color = Color.White.copy(alpha = 0.72f),
                maxLines = 1
            )
        }
    }
}
