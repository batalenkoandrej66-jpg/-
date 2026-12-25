package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.ControlPresetEntity
import com.example.data.local.CustomButtonItem
import com.example.data.local.CustomControlTemplates
import com.example.data.local.CustomControlsCodec
import com.example.data.local.MouseMode
import com.example.ui.components.CustomButtonEditorDialog
import com.example.ui.components.CustomControlsOverlay
import com.example.ui.theme.PadFaceA
import com.example.ui.theme.PadFaceB
import com.example.ui.theme.PadFaceX
import com.example.ui.theme.PadFaceY
import com.example.ui.viewmodel.ControlsUiState
import kotlin.math.roundToInt

@Composable
fun ControlsScreen(
    state: ControlsUiState,
    onSelectPreset: (Long) -> Unit,
    onUpdatePreset: (ControlPresetEntity) -> Unit,
    onCreatePreset: (String) -> Unit,
    onDeletePreset: (ControlPresetEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.action_new_preset)) },
            text = {
                OutlinedTextField(
                    value = newPresetName,
                    onValueChange = { newPresetName = it },
                    label = { Text("Название пресета") },
                    placeholder = { Text("Гонки / Аркады") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_preset_name_input")
                )
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreatePreset(newPresetName)
                        newPresetName = ""
                        showCreateDialog = false
                    },
                    modifier = Modifier.testTag("confirm_create_preset_button")
                ) {
                    Text(stringResource(R.string.action_save))
                }
            }
        )
    }

    val preset = state.selectedPreset

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.controls_title),
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = stringResource(R.string.controls_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = { showCreateDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.primary
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("new_preset_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Пресет")
                    }
                }
            }

            if (state.presets.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        state.presets.forEach { item ->
                            val selected = item.id == preset?.id
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectPreset(item.id) },
                                label = { Text(item.name) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Gamepad,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                                    selectedLeadingIconColor = MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier.testTag("preset_chip_${item.id}")
                            )
                        }
                    }
                }
            }

            if (preset != null) {
                item {
                    GamepadLivePreview(preset = preset)
                }

                item {
                    CustomLayoutSummaryCard(
                        preset = preset,
                        onUpdatePreset = onUpdatePreset
                    )
                }

                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Tune,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Параметры оверлея",
                                        style = MaterialTheme.typography.titleLarge
                                    )
                                }
                                if (state.presets.size > 1) {
                                    IconButton(
                                        onClick = { onDeletePreset(preset) },
                                        modifier = Modifier.testTag("delete_preset_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = stringResource(R.string.action_delete),
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }

                            PresetSlider(
                                label = stringResource(R.string.preset_opacity),
                                valueText = "${(preset.overlayOpacity * 100).roundToInt()}%",
                                value = preset.overlayOpacity,
                                range = 0.25f..1.0f,
                                onChange = { onUpdatePreset(preset.copy(overlayOpacity = it)) }
                            )
                            PresetSlider(
                                label = stringResource(R.string.preset_scale),
                                valueText = "${(preset.controlScale * 100).roundToInt()}%",
                                value = preset.controlScale,
                                range = 0.7f..1.3f,
                                onChange = { onUpdatePreset(preset.copy(controlScale = it)) }
                            )
                            PresetSlider(
                                label = stringResource(R.string.preset_mouse_sens),
                                valueText = String.format("%.2fx", preset.mouseSensitivity),
                                value = preset.mouseSensitivity,
                                range = 0.5f..3.0f,
                                onChange = { onUpdatePreset(preset.copy(mouseSensitivity = it)) }
                            )
                            PresetSlider(
                                label = stringResource(R.string.preset_deadzone),
                                valueText = "${(preset.deadzone * 100).roundToInt()}%",
                                value = preset.deadzone,
                                range = 0.02f..0.30f,
                                onChange = { onUpdatePreset(preset.copy(deadzone = it)) }
                            )
                        }
                    }
                }

                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Mouse,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                                Text(
                                    text = "Режим мыши и элементы",
                                    style = MaterialTheme.typography.titleLarge
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                MouseMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = preset.mouseModeEnum == mode,
                                        onClick = { onUpdatePreset(preset.copy(defaultMouseMode = mode.name)) },
                                        label = {
                                            Text(
                                                text = if (mode == MouseMode.ABSOLUTE) "Абсолют (тач)"
                                                else "FPS (относит.)",
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.secondary
                                        )
                                    )
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                            PresetSwitchRow(
                                title = stringResource(R.string.preset_invert_y),
                                checked = preset.invertYAxis,
                                onCheckedChange = { onUpdatePreset(preset.copy(invertYAxis = it)) }
                            )
                            PresetSwitchRow(
                                title = stringResource(R.string.preset_haptics),
                                checked = preset.hapticsEnabled,
                                onCheckedChange = { onUpdatePreset(preset.copy(hapticsEnabled = it)) }
                            )
                            PresetSwitchRow(
                                title = stringResource(R.string.preset_show_shoulders),
                                checked = preset.showShoulderTriggers,
                                onCheckedChange = { onUpdatePreset(preset.copy(showShoulderTriggers = it)) }
                            )
                            PresetSwitchRow(
                                title = stringResource(R.string.preset_show_dpad),
                                checked = preset.showDpad,
                                onCheckedChange = { onUpdatePreset(preset.copy(showDpad = it)) }
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun GamepadLivePreview(preset: ControlPresetEntity) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(156.dp),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color(0xFF0B121D),
                            Color(0xFF101B29),
                            Color(0xFF0C1018)
                        )
                    )
                )
                .padding(14.dp)
        ) {
            Text(
                text = "ПРЕВЬЮ • ${preset.name.uppercase()}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.TopCenter)
            )

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(preset.overlayOpacity),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val stickSize = (54f * preset.controlScale).dp
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (preset.showShoulderTriggers) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MiniShoulderPill("LT")
                            MiniShoulderPill("LB")
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(stickSize)
                                .clip(CircleShape)
                                .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.8f), CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(stickSize * 0.44f)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
                            )
                        }
                        if (preset.showDpad) {
                            Text(
                                text = "✚",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                            )
                        }
                    }
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (preset.showShoulderTriggers) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MiniShoulderPill("RB")
                            MiniShoulderPill("RT")
                        }
                    }
                    val btnSize = (24f * preset.controlScale).dp
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        MiniFaceBtn("Y", PadFaceY, btnSize)
                        Row(horizontalArrangement = Arrangement.spacedBy((16f * preset.controlScale).dp)) {
                            MiniFaceBtn("X", PadFaceX, btnSize)
                            MiniFaceBtn("B", PadFaceB, btnSize)
                        }
                        MiniFaceBtn("A", PadFaceA, btnSize)
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniShoulderPill(label: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun MiniFaceBtn(label: String, color: Color, size: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .border(1.5.dp, color, CircleShape)
            .background(color.copy(alpha = 0.22f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}

@Composable
private fun PresetSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        )
    }
}

@Composable
private fun PresetSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}

@Composable
private fun CustomLayoutSummaryCard(
    preset: ControlPresetEntity,
    onUpdatePreset: (ControlPresetEntity) -> Unit
) {
    val buttons = remember(preset.customButtonsJson) {
        CustomControlsCodec.decode(preset.customButtonsJson)
    }
    var showEditor by remember { mutableStateOf(false) }

    if (showEditor) {
        val startList = buttons.ifEmpty { CustomControlTemplates.wasdMouse() }
        CustomLayoutEditorDialog(
            presetName = preset.name,
            initialButtons = startList,
            opacity = preset.overlayOpacity,
            scale = preset.controlScale,
            onSave = { updated ->
                onUpdatePreset(preset.copy(customButtonsJson = CustomControlsCodec.encode(updated)))
                showEditor = false
            },
            onDismiss = { showEditor = false }
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Своё управление (кнопки)",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (buttons.isEmpty()) {
                            "Выберите шаблон или создайте свои клавиши"
                        } else {
                            "Сохранено кнопок: ${buttons.size} • режим «Своё»"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = { showEditor = true },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.secondary
                    ),
                    modifier = Modifier.testTag("open_custom_editor_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Редактор")
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = false,
                    onClick = {
                        onUpdatePreset(
                            preset.copy(customButtonsJson = CustomControlsCodec.encode(CustomControlTemplates.wasdMouse()))
                        )
                    },
                    label = { Text("WASD + Мышь") }
                )
                FilterChip(
                    selected = false,
                    onClick = {
                        onUpdatePreset(
                            preset.copy(customButtonsJson = CustomControlsCodec.encode(CustomControlTemplates.shooter()))
                        )
                    },
                    label = { Text("Шутер") }
                )
                FilterChip(
                    selected = false,
                    onClick = {
                        onUpdatePreset(
                            preset.copy(customButtonsJson = CustomControlsCodec.encode(CustomControlTemplates.racing()))
                        )
                    },
                    label = { Text("Гонки") }
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

            PresetSwitchRow(
                title = "Мышь / тачпад на пустом месте экрана",
                checked = preset.customTouchpadEnabled,
                onCheckedChange = { onUpdatePreset(preset.copy(customTouchpadEnabled = it)) }
            )
        }
    }
}

@Composable
private fun CustomLayoutEditorDialog(
    presetName: String,
    initialButtons: List<CustomButtonItem>,
    opacity: Float,
    scale: Float,
    onSave: (List<CustomButtonItem>) -> Unit,
    onDismiss: () -> Unit
) {
    var working by remember { mutableStateOf(initialButtons) }
    var showAddDialog by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CustomButtonItem?>(null) }

    if (showAddDialog) {
        CustomButtonEditorDialog(
            initial = null,
            onDismiss = { showAddDialog = false },
            onSave = { item ->
                working = working + item
                showAddDialog = false
            }
        )
    }

    val target = editing
    if (target != null) {
        CustomButtonEditorDialog(
            initial = target,
            onDismiss = { editing = null },
            onSave = { updated ->
                working = working.map { if (it.id == updated.id) updated else it }
                editing = null
            },
            onDelete = { toDelete ->
                working = working.filterNot { it.id == toDelete.id }
                editing = null
            }
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF070A0F))
        ) {
            CustomControlsOverlay(
                buttons = working,
                opacity = opacity,
                scale = scale,
                hapticsEnabled = false,
                editMode = true,
                onInput = {},
                onMoveButton = { id, nx, ny ->
                    working = working.map { if (it.id == id) it.copy(normX = nx, normY = ny) else it }
                },
                onTapEditButton = { editing = it }
            )

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xEE0D131C),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 12.dp, vertical = 18.dp)
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = presetName,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    FilterChip(
                        selected = false,
                        onClick = { showAddDialog = true },
                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Кнопка") },
                        modifier = Modifier.testTag("editor_add_custom_btn")
                    )
                    FilterChip(
                        selected = false,
                        onClick = { working = CustomControlTemplates.wasdMouse() },
                        label = { Text("WASD") }
                    )
                    FilterChip(
                        selected = false,
                        onClick = { working = CustomControlTemplates.shooter() },
                        label = { Text("Шутер") }
                    )
                    FilterChip(
                        selected = false,
                        onClick = { working = CustomControlTemplates.racing() },
                        label = { Text("Гонки") }
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Отмена")
                    }
                    Button(
                        onClick = { onSave(working) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        ),
                        modifier = Modifier.testTag("editor_save_layout_btn")
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Сохранить")
                    }
                }
            }

            Text(
                text = "Перетаскивайте кнопки по экрану • Нажмите на кнопку, чтобы изменить или удалить",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 18.dp, start = 16.dp, end = 16.dp)
            )
        }
    }
}

