package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.ControlMode
import com.example.data.local.MouseMode
import com.example.data.local.ScaleMode
import com.example.data.local.StreamQuality
import com.example.data.remote.RemoteInputEvent
import com.example.data.remote.RemoteSystemAction
import com.example.data.remote.SystemShortcut
import com.example.data.remote.TransportMode
import com.example.data.remote.VideoCodecMode
import com.example.ui.viewmodel.ActiveSessionUiState
import com.example.ui.viewmodel.ToolsDrawerTab

@Composable
fun StreamToolsDrawer(
    visible: Boolean,
    state: ActiveSessionUiState,
    remoteWidth: Int,
    remoteHeight: Int,
    onClose: () -> Unit,
    onSelectTab: (ToolsDrawerTab) -> Unit,
    onFpsChange: (Int) -> Unit,
    onQualityChange: (StreamQuality) -> Unit,
    onCustomParamsChange: (Int, Int) -> Unit,
    onTrueColorChange: (Boolean) -> Unit,
    onCodecModeChange: (VideoCodecMode) -> Unit,
    onTransportModeChange: (TransportMode) -> Unit,
    onBitrateChange: (Int) -> Unit,
    onRequestIdr: () -> Unit,
    onApplyGameMode: () -> Unit,
    onApplyBudgetMode: () -> Unit,
    onSwitchMonitor: (Int) -> Unit,
    onSetResolution: (Int, Int) -> Unit,
    onRestoreResolution: () -> Unit,
    onScaleModeChange: (ScaleMode) -> Unit,
    onAdaptiveAntiOcclusionChange: (Boolean) -> Unit,
    onEnterMiniWindow: () -> Unit,
    onControlModeChange: (ControlMode) -> Unit,
    onToggleEditLayout: () -> Unit,
    onToggleMouseMode: () -> Unit,
    onResetZoom: () -> Unit,
    onToggleShortcuts: () -> Unit,
    onOpacityChange: (Float) -> Unit,
    onScaleChange: (Float) -> Unit,
    onInput: (RemoteInputEvent) -> Unit,
    onOpenUnicodeInput: () -> Unit,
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
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        // Затемнение фона для закрытия тапом мимо шторки
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable(onClick = onClose)
            )
        }

        // Выдвижная шторка справа в стиле StarDesk Display + PulseDeck Dark
        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(min = 310.dp, max = 380.dp)
                    .testTag("stream_tools_drawer"),
                color = Color(0xF512161D),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Заголовок шторки
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        IconButton(onClick = onClose, modifier = Modifier.testTag("drawer_close_button")) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Закрыть панель",
                                tint = Color.White
                            )
                        }
                        Text(
                            text = state.drawerTab.label,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                        IconButton(onClick = onDisconnect, modifier = Modifier.testTag("drawer_disconnect_button")) {
                            Icon(
                                imageVector = Icons.Rounded.PowerSettingsNew,
                                contentDescription = "Отключиться",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    // Вкладки
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ToolsDrawerTab.entries.forEach { tab ->
                            val selected = state.drawerTab == tab
                            val badge = if (tab == ToolsDrawerTab.CHAT && state.unreadChatCount > 0) {
                                " (${state.unreadChatCount})"
                            } else ""
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectTab(tab) },
                                label = { Text("${tab.label}$badge", maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                                    selectedLabelColor = MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier.testTag("drawer_tab_${tab.name.lowercase()}")
                            )
                        }
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                    when (state.drawerTab) {
                        ToolsDrawerTab.DISPLAY -> DisplayTabContent(
                            state = state,
                            remoteWidth = remoteWidth,
                            remoteHeight = remoteHeight,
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
                            onScaleModeChange = onScaleModeChange,
                            onAdaptiveAntiOcclusionChange = onAdaptiveAntiOcclusionChange,
                            onEnterMiniWindow = onEnterMiniWindow
                        )

                        ToolsDrawerTab.CONTROLS -> ControlsTabContent(
                            state = state,
                            onControlModeChange = onControlModeChange,
                            onToggleEditLayout = onToggleEditLayout,
                            onToggleMouseMode = onToggleMouseMode,
                            onResetZoom = onResetZoom,
                            onToggleShortcuts = onToggleShortcuts,
                            onOpacityChange = onOpacityChange,
                            onScaleChange = onScaleChange,
                            onInput = onInput,
                            onOpenUnicodeInput = onOpenUnicodeInput
                        )

                        ToolsDrawerTab.CHAT -> ChatTabContent(
                            state = state,
                            onSendChat = onSendChat
                        )

                        ToolsDrawerTab.FILES_PC -> FilesAndPcTabContent(
                            state = state,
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
                            onDisconnect = onDisconnect
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DisplayTabContent(
    state: ActiveSessionUiState,
    remoteWidth: Int,
    remoteHeight: Int,
    onFpsChange: (Int) -> Unit,
    onQualityChange: (StreamQuality) -> Unit,
    onCustomParamsChange: (Int, Int) -> Unit,
    onTrueColorChange: (Boolean) -> Unit,
    onCodecModeChange: (VideoCodecMode) -> Unit,
    onTransportModeChange: (TransportMode) -> Unit,
    onBitrateChange: (Int) -> Unit,
    onRequestIdr: () -> Unit,
    onApplyGameMode: () -> Unit,
    onApplyBudgetMode: () -> Unit,
    onSwitchMonitor: (Int) -> Unit,
    onSetResolution: (Int, Int) -> Unit,
    onRestoreResolution: () -> Unit,
    onScaleModeChange: (ScaleMode) -> Unit,
    onAdaptiveAntiOcclusionChange: (Boolean) -> Unit,
    onEnterMiniWindow: () -> Unit
) {
    var showFpsMenu by remember { mutableStateOf(false) }
    var showQualityMenu by remember { mutableStateOf(false) }
    var showResMenu by remember { mutableStateOf(false) }
    var showScaleMenu by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(
            onClick = onApplyGameMode,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = Color(0xFF0A0E14)
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("drawer_game_mode_button")
        ) {
            Text(
                text = "Игровой режим (CS2 / BeamNG)",
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
        Button(
            onClick = onApplyBudgetMode,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.primary
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("drawer_budget_mode_button")
        ) {
            Text(
                text = "Макс. FPS (слабый телефон)",
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
        DrawerSectionLabel("Частота кадров и качество")
        DrawerCard {
            Box {
                DrawerRowItem(
                    title = "Частота кадров",
                    value = "${state.targetFps} FPS",
                    trailingIcon = Icons.Rounded.UnfoldMore,
                    onClick = { showFpsMenu = true },
                    tag = "drawer_fps_picker"
                )
                DropdownMenu(
                    expanded = showFpsMenu,
                    onDismissRequest = { showFpsMenu = false },
                    modifier = Modifier.background(Color(0xFF1F2630))
                ) {
                    listOf(30, 60, 90, 120, 144).forEach { fps ->
                        DropdownMenuItem(
                            text = { Text("$fps FPS", color = Color.White) },
                            leadingIcon = {
                                if (state.targetFps == fps) {
                                    Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                                }
                            },
                            onClick = {
                                showFpsMenu = false
                                onFpsChange(fps)
                            }
                        )
                    }
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            Box {
                DrawerRowItem(
                    title = "Качество картинки",
                    value = state.quality.displayName,
                    trailingIcon = Icons.Rounded.UnfoldMore,
                    onClick = { showQualityMenu = true },
                    tag = "drawer_quality_picker"
                )
                DropdownMenu(
                    expanded = showQualityMenu,
                    onDismissRequest = { showQualityMenu = false },
                    modifier = Modifier.background(Color(0xFF1F2630))
                ) {
                    StreamQuality.entries.forEach { q ->
                        DropdownMenuItem(
                            text = {
                                val sub = when (q) {
                                    StreamQuality.AUTO -> "Авто (под пинг)"
                                    StreamQuality.ULTRA_4K -> "Ультра 4K (3840px)"
                                    StreamQuality.HIGH_2K -> "Высокое 2K (2560px)"
                                    StreamQuality.BALANCED_1080P_HQ -> "Баланс 1080p HQ"
                                    StreamQuality.PERFORMANCE_1080P -> "Скорость 1080p"
                                    StreamQuality.ECONOMY_540P -> "Бюджет 540p (макс. FPS)"
                                    StreamQuality.CUSTOM -> "Своё (слайдеры)"
                                }
                                Text(sub, color = Color.White)
                            },
                            leadingIcon = {
                                if (state.quality == q) {
                                    Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                                }
                            },
                            onClick = {
                                showQualityMenu = false
                                onQualityChange(q)
                            }
                        )
                    }
                }
            }
            if (state.quality == StreamQuality.CUSTOM) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text(
                        text = "Ширина: ${state.customWidth}px",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = state.customWidth.toFloat(),
                        onValueChange = { onCustomParamsChange(it.toInt(), state.customQuality) },
                        valueRange = 640f..3840f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        )
                    )
                    Text(
                        text = "Чёткость JPEG: ${state.customQuality}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = state.customQuality.toFloat(),
                        onValueChange = { onCustomParamsChange(state.customWidth, it.toInt()) },
                        valueRange = 40f..95f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.secondary,
                            activeTrackColor = MaterialTheme.colorScheme.secondary
                        )
                    )
                }
            }
        }

        DrawerSectionLabel("Видеодвижок и канал")
        DrawerCard {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Активно: ${state.activeCodecLabel} • ${state.activeTransportLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VideoCodecMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.codecMode == mode,
                            onClick = { onCodecModeChange(mode) },
                            label = { Text(mode.displayName, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.testTag("drawer_codec_${mode.wireValue}")
                        )
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TransportMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.transportMode == mode,
                            onClick = { onTransportModeChange(mode) },
                            label = { Text(mode.displayName, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.22f),
                                selectedLabelColor = MaterialTheme.colorScheme.secondary
                            ),
                            modifier = Modifier.testTag("drawer_transport_${mode.wireValue}")
                        )
                    }
                }
                Text(
                    text = "Битрейт H.264: ${state.bitrateMbps} Мбит/с",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = state.bitrateMbps.toFloat(),
                    onValueChange = { onBitrateChange(it.toInt()) },
                    valueRange = 4f..40f,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier.testTag("drawer_bitrate_slider")
                )
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DrawerRowItem(
                title = "Обновить кадр (IDR)",
                value = "Сброс",
                leadingIcon = Icons.Rounded.Refresh,
                onClick = onRequestIdr,
                tag = "drawer_request_idr_button"
            )
        }

        DrawerSectionLabel("Цветопередача")
        DrawerCard {
            DrawerSwitchItem(
                title = "True Color (4:4:4)",
                subtitle = "Макс. чёткость текста и цветов без сжатия",
                checked = state.trueColor,
                onCheckedChange = onTrueColorChange,
                tag = "drawer_true_color_switch"
            )
        }

        DrawerSectionLabel("Мониторы и разрешение")
        DrawerCard {
            val mons = state.monitors
            if (mons.isEmpty()) {
                DrawerRowItem(
                    title = "Экран 1",
                    value = "$remoteWidth × $remoteHeight",
                    onClick = {}
                )
            } else {
                mons.forEachIndexed { idx, mon ->
                    val selected = mon.index == state.activeMonitorIdx
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { onSwitchMonitor(mon.index) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (selected) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = mon.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (idx < mons.lastIndex) HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            Box {
                DrawerRowItem(
                    title = "Разрешение ПК",
                    value = "$remoteWidth × $remoteHeight",
                    trailingIcon = Icons.Rounded.UnfoldMore,
                    onClick = { if (state.resolutions.isNotEmpty()) showResMenu = true },
                    tag = "drawer_resolution_picker"
                )
                DropdownMenu(
                    expanded = showResMenu,
                    onDismissRequest = { showResMenu = false },
                    modifier = Modifier.background(Color(0xFF1F2630))
                ) {
                    state.resolutions.forEach { res ->
                        DropdownMenuItem(
                            text = { Text(res.label, color = Color.White) },
                            onClick = {
                                showResMenu = false
                                onSetResolution(res.width, res.height)
                            }
                        )
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                    DropdownMenuItem(
                        text = { Text("Вернуть родное", color = MaterialTheme.colorScheme.primary) },
                        leadingIcon = { Icon(Icons.Rounded.Restore, null, tint = MaterialTheme.colorScheme.primary) },
                        onClick = {
                            showResMenu = false
                            onRestoreResolution()
                        }
                    )
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            Box {
                DrawerRowItem(
                    title = "Масштаб",
                    value = state.scaleMode.displayName,
                    trailingIcon = Icons.Rounded.UnfoldMore,
                    onClick = { showScaleMenu = true },
                    tag = "drawer_scale_picker"
                )
                DropdownMenu(
                    expanded = showScaleMenu,
                    onDismissRequest = { showScaleMenu = false },
                    modifier = Modifier.background(Color(0xFF1F2630))
                ) {
                    ScaleMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.displayName, color = Color.White) },
                            leadingIcon = {
                                if (state.scaleMode == mode) {
                                    Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                                }
                            },
                            onClick = {
                                showScaleMenu = false
                                onScaleModeChange(mode)
                            }
                        )
                    }
                }
            }
        }

        DrawerCard {
            DrawerSwitchItem(
                title = "Адаптивный вырез",
                subtitle = "Не перекрывать картинку камерой и краями экрана",
                checked = state.adaptiveAntiOcclusion,
                onCheckedChange = onAdaptiveAntiOcclusionChange,
                tag = "drawer_anti_occlusion_switch"
            )
        }

        DrawerCard {
            DrawerRowItem(
                title = "Мини-окно (PiP)",
                value = "Открыть",
                leadingIcon = Icons.Rounded.PictureInPictureAlt,
                onClick = onEnterMiniWindow,
                tag = "drawer_mini_window_button"
            )
        }
    }
}

@Composable
private fun ControlsTabContent(
    state: ActiveSessionUiState,
    onControlModeChange: (ControlMode) -> Unit,
    onToggleEditLayout: () -> Unit,
    onToggleMouseMode: () -> Unit,
    onResetZoom: () -> Unit,
    onToggleShortcuts: () -> Unit,
    onOpacityChange: (Float) -> Unit,
    onScaleChange: (Float) -> Unit,
    onInput: (RemoteInputEvent) -> Unit,
    onOpenUnicodeInput: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DrawerSectionLabel("Режим управления")
        DrawerCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ControlMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.controlMode == mode,
                        onClick = { onControlModeChange(mode) },
                        label = { Text(mode.displayName) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DrawerRowItem(
                title = "Редактировать свой макет",
                value = "Перетащить",
                leadingIcon = Icons.Rounded.Edit,
                onClick = onToggleEditLayout,
                tag = "drawer_edit_layout_button"
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DrawerRowItem(
                title = "Режим мыши",
                value = if (state.mouseMode == MouseMode.RELATIVE) "FPS" else "Абсолютный",
                leadingIcon = Icons.Rounded.Mouse,
                onClick = onToggleMouseMode,
                tag = "drawer_mouse_mode_button"
            )
            if (state.zoomScale > 1.02f) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                DrawerRowItem(
                    title = "Сбросить зум",
                    value = String.format("%.1f×", state.zoomScale),
                    leadingIcon = Icons.Rounded.ZoomOutMap,
                    onClick = onResetZoom
                )
            }
        }

        DrawerSectionLabel("Вид кнопок")
        DrawerCard {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    text = "Прозрачность: ${(state.overlayOpacity * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = state.overlayOpacity,
                    onValueChange = onOpacityChange,
                    valueRange = 0.25f..1.0f
                )
                Text(
                    text = "Размер: ${(state.controlScale * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = state.controlScale,
                    onValueChange = onScaleChange,
                    valueRange = 0.7f..1.3f,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.secondary,
                        activeTrackColor = MaterialTheme.colorScheme.secondary
                    )
                )
            }
        }

        DrawerSectionLabel("Клавиатура и горячие клавиши")
        DrawerCard {
            DrawerRowItem(
                title = "Ввести текст (кириллица)",
                value = "Открыть",
                leadingIcon = Icons.Rounded.Keyboard,
                onClick = onOpenUnicodeInput,
                tag = "drawer_unicode_input_button"
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DrawerSwitchItem(
                title = "Панель горячих клавиш",
                subtitle = "Закрепить над экраном",
                checked = state.showShortcutsBar,
                onCheckedChange = { onToggleShortcuts() }
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SystemShortcut.entries.forEach { sc ->
                    FilterChip(
                        selected = false,
                        onClick = { onInput(RemoteInputEvent.ShortcutCombo(sc)) },
                        label = { Text(sc.label) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatTabContent(
    state: ActiveSessionUiState,
    onSendChat: (String) -> Unit
) {
    var draft by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.chatMessages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Сообщений пока нет.\nНапишите — текст мгновенно появится в окне чата на ПК.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                state.chatMessages.forEach { msg ->
                    val align = if (msg.fromPhone) Alignment.End else Alignment.Start
                    val bg = if (msg.fromPhone) MaterialTheme.colorScheme.primaryContainer else Color(0xFF232A35)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = align
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = bg,
                            modifier = Modifier.widthIn(max = 260.dp)
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(
                                    text = if (msg.fromPhone) "Вы" else "ПК",
                                    fontSize = 10.sp,
                                    color = if (msg.fromPhone) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                                )
                                Text(
                                    text = msg.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text("Сообщение на ПК…") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("drawer_chat_input")
            )
            IconButton(
                onClick = {
                    if (draft.isNotBlank()) {
                        onSendChat(draft)
                        draft = ""
                    }
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .testTag("drawer_chat_send_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Отправить",
                    tint = Color(0xFF0A0E14)
                )
            }
        }
    }
}

@Composable
private fun FilesAndPcTabContent(
    state: ActiveSessionUiState,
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
    onDisconnect: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DrawerSectionLabel("Звук с ПК")
        DrawerCard {
            DrawerSwitchItem(
                title = "Звук компьютера",
                subtitle = "Передавать звук игр и системы на телефон",
                checked = state.audioEnabled,
                onCheckedChange = onToggleAudio,
                tag = "drawer_audio_switch"
            )
            if (state.audioEnabled) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Slider(
                        value = state.audioVolume,
                        onValueChange = onAudioVolumeChange,
                        valueRange = 0f..1f,
                        modifier = Modifier.weight(1f)
                    )
                    Text("${(state.audioVolume * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = Color.White)
                }
            }
        }

        DrawerSectionLabel("Приватность и буфер обмена")
        DrawerCard {
            DrawerSwitchItem(
                title = "Чёрный экран на ПК",
                subtitle = "Скрывает монитор от посторонних, но вы видите рабочий стол",
                checked = state.privacyEnabled,
                onCheckedChange = onTogglePrivacy,
                tag = "drawer_privacy_switch"
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DrawerSwitchItem(
                title = "Заблокировать мышь/клавиатуру ПК",
                subtitle = "Нужен запуск хоста от имени администратора",
                checked = state.inputLocked,
                onCheckedChange = onToggleInputLock,
                tag = "drawer_input_lock_switch"
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onCopyFromPc,
                    modifier = Modifier.weight(1f).testTag("drawer_clipboard_get")
                ) {
                    Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("С ПК", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onPasteToPc,
                    modifier = Modifier.weight(1f).testTag("drawer_clipboard_set")
                ) {
                    Icon(Icons.Rounded.ContentPaste, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("На ПК", maxLines = 1)
                }
            }
        }

        DrawerSectionLabel("Файлы (${state.remoteFolder})")
        DrawerCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onPickUploadFile,
                    modifier = Modifier.weight(1f).testTag("drawer_upload_file"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color(0xFF0A0E14)
                    )
                ) {
                    Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Отправить", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onRefreshFiles,
                    modifier = Modifier.testTag("drawer_refresh_files")
                ) {
                    Icon(Icons.Rounded.Refresh, "Обновить список файлов", modifier = Modifier.size(18.dp))
                }
            }
            state.fileProgress?.let { prog ->
                val frac = if (prog.totalBytes > 0) prog.transferredBytes.toFloat() / prog.totalBytes.toFloat() else 0f
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text(
                        text = (if (prog.isUpload) "Отправка: " else "Скачивание: ") + prog.fileName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    LinearProgressIndicator(progress = { frac.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                }
            }
            if (state.remoteFiles.isEmpty()) {
                Text(
                    text = "Папка пуста. Отправьте файл с телефона или сделайте скриншот ПК.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            } else {
                state.remoteFiles.take(12).forEach { file ->
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { onDownloadFile(file.name) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(file.name, style = MaterialTheme.typography.bodySmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(formatFileSize(file.sizeBytes), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Rounded.Download, "Скачать ${file.name}", tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        DrawerSectionLabel("Система ПК")
        DrawerCard {
            DrawerRowItem("Скриншот в папку ПК", "PNG", leadingIcon = Icons.Rounded.CameraAlt, onClick = { onSystemAction(RemoteSystemAction.SCREENSHOT) })
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DrawerRowItem("Диспетчер задач", "", leadingIcon = Icons.Rounded.Memory, onClick = { onSystemAction(RemoteSystemAction.TASKMGR) })
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DrawerRowItem("Показать рабочий стол", "Win+D", leadingIcon = Icons.Rounded.DesktopWindows, onClick = { onSystemAction(RemoteSystemAction.MINIMIZE_ALL) })
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DrawerRowItem("Заблокировать экран ПК", "Win+L", leadingIcon = Icons.Rounded.Lock, onClick = { onSystemAction(RemoteSystemAction.LOCK) })
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DrawerRowItem("Спящий режим", "", leadingIcon = Icons.Rounded.Bedtime, onClick = { onSystemAction(RemoteSystemAction.SLEEP) })
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DrawerRowItem("Перезагрузить ПК", "С подтверждением", leadingIcon = Icons.Rounded.RestartAlt, onClick = { onSystemAction(RemoteSystemAction.REBOOT) })
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            DrawerRowItem("Выключить ПК", "С подтверждением", leadingIcon = Icons.Rounded.PowerSettingsNew, onClick = { onSystemAction(RemoteSystemAction.SHUTDOWN) })
        }

        OutlinedButton(
            onClick = onDisconnect,
            modifier = Modifier.fillMaxWidth().testTag("drawer_bottom_disconnect"),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
        ) {
            Text("Отключиться от ПК")
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun DrawerSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = Color(0xFF9EA8B6),
        modifier = Modifier.padding(start = 4.dp, top = 2.dp)
    )
}

@Composable
private fun DrawerCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF242A33),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.07f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column { content() }
    }
}

@Composable
private fun DrawerRowItem(
    title: String,
    value: String,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    trailingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
    tag: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            if (leadingIcon != null) {
                Icon(leadingIcon, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
            }
            Text(title, style = MaterialTheme.typography.bodyMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (value.isNotEmpty()) {
                Text(value, style = MaterialTheme.typography.bodySmall, color = Color(0xFFB4BDCB))
            }
            if (trailingIcon != null) {
                Icon(trailingIcon, null, tint = Color(0xFFB4BDCB), modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun DrawerSwitchItem(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = Color.White)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, fontSize = 11.sp, color = Color(0xFF9EA8B6), lineHeight = 14.sp)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format("%.1f МБ", bytes / (1024f * 1024f))
    bytes >= 1024 -> "${bytes / 1024} КБ"
    else -> "$bytes Б"
}
