package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.ControlMode
import com.example.data.local.ControlPresetEntity
import com.example.data.local.PcProfileEntity
import com.example.data.local.RemoteProtocol
import com.example.data.local.StreamQuality
import com.example.data.remote.DiscoveredHost
import com.example.data.remote.NetworkValidators

@Composable
fun ConsoleBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val bg = MaterialTheme.colorScheme.background
    val cyanGlow = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    val purpleGlow = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.08f)

    Box(
        modifier = modifier
            .background(bg)
            .background(
                Brush.radialGradient(
                    colors = listOf(cyanGlow, Color.Transparent),
                    radius = 900f
                )
            )
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, purpleGlow, bg)
                )
            )
    ) {
        content()
    }
}

@Composable
fun AsyncDrawableBanner(
    resId: Int,
    contentDescription: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    val previewPainter = if (LocalInspectionMode.current) painterResource(resId) else null
    AsyncImage(
        model = resId,
        contentDescription = contentDescription,
        placeholder = previewPainter,
        error = previewPainter,
        contentScale = contentScale,
        modifier = modifier
    )
}

@Composable
fun StatusPill(
    label: String,
    color: Color,
    isChecking: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.14f),
        border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isChecking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(10.dp),
                    color = color,
                    strokeWidth = 1.5.dp
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(color)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = color,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun AddEditPcDialog(
    initial: PcProfileEntity?,
    presets: List<ControlPresetEntity>,
    onDismiss: () -> Unit,
    onSave: (PcProfileEntity) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var ip by remember { mutableStateOf(initial?.ipAddress ?: "") }
    var port by remember { mutableStateOf(initial?.port?.toString() ?: RemoteProtocol.PULSEDECK_WS.defaultPort.toString()) }
    var protocol by remember { mutableStateOf(initial?.protocolEnum ?: RemoteProtocol.PULSEDECK_WS) }
    var password by remember { mutableStateOf(initial?.password ?: "") }
    var mac by remember { mutableStateOf(initial?.macAddress ?: "") }
    var defaultMode by remember { mutableStateOf(initial?.defaultModeEnum ?: ControlMode.GAMEPAD) }
    var quality by remember { mutableStateOf(initial?.qualityEnum ?: StreamQuality.BALANCED_1080P_HQ) }
    var targetFps by remember { mutableIntStateOf(initial?.targetFps ?: 120) }
    var useTls by remember { mutableStateOf(initial?.useTls ?: false) }
    var selectedPresetId by remember {
        mutableStateOf(initial?.presetId ?: presets.firstOrNull()?.id ?: 1L)
    }

    var nameError by remember { mutableStateOf<String?>(null) }
    var ipError by remember { mutableStateOf<String?>(null) }
    var portError by remember { mutableStateOf<String?>(null) }
    var macError by remember { mutableStateOf<String?>(null) }

    val errName = stringResource(R.string.error_empty_name)
    val errIp = stringResource(R.string.error_invalid_ip)
    val errPort = stringResource(R.string.error_invalid_port)
    val errMac = stringResource(R.string.error_invalid_mac)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Computer,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (initial == null) {
                        stringResource(R.string.dialog_add_pc_title)
                    } else {
                        stringResource(R.string.dialog_edit_pc_title)
                    },
                    style = MaterialTheme.typography.titleLarge
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                    cursorColor = MaterialTheme.colorScheme.primary
                )

                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameError = null
                    },
                    label = { Text(stringResource(R.string.field_pc_name)) },
                    placeholder = { Text("Игровой ПК") },
                    isError = nameError != null,
                    supportingText = nameError?.let { { Text(it) } },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pc_name_input")
                )

                Text(
                    text = stringResource(R.string.field_protocol),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RemoteProtocol.entries.forEach { proto ->
                        FilterChip(
                            selected = protocol == proto,
                            onClick = {
                                if (protocol != proto) {
                                    protocol = proto
                                    if (initial == null || port == RemoteProtocol.PULSEDECK_WS.defaultPort.toString() || port == RemoteProtocol.VNC_RFB.defaultPort.toString()) {
                                        port = proto.defaultPort.toString()
                                    }
                                }
                            },
                            label = { Text(proto.displayName, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("protocol_chip_${proto.name.lowercase()}")
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = ip,
                        onValueChange = { raw ->
                            val parsed = NetworkValidators.parseEndpoint(raw, port.toIntOrNull(), useTls)
                            ip = parsed.host
                            if (parsed.port != null) {
                                port = parsed.port.toString()
                                portError = null
                            }
                            if (parsed.useTls != useTls) {
                                useTls = parsed.useTls
                                if (!parsed.useTls && port == "443") {
                                    port = RemoteProtocol.PULSEDECK_WS.defaultPort.toString()
                                    portError = null
                                } else if (parsed.useTls && port == RemoteProtocol.PULSEDECK_WS.defaultPort.toString()) {
                                    port = "443"
                                    portError = null
                                }
                            }
                            ipError = null
                        },
                        label = { Text(stringResource(R.string.field_ip_address)) },
                        placeholder = { Text("192.168.1.42 или wss://...") },
                        isError = ipError != null,
                        supportingText = {
                            Text(ipError ?: "IP компьютера или ссылка wss:// из PulseDeckHost.exe")
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.labelMedium,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        colors = fieldColors,
                        modifier = Modifier
                            .weight(1.7f)
                            .testTag("pc_ip_input")
                    )

                    OutlinedTextField(
                        value = port,
                        onValueChange = {
                            port = it.filter(Char::isDigit).take(5)
                            portError = null
                        },
                        label = { Text(stringResource(R.string.field_port)) },
                        isError = portError != null,
                        supportingText = portError?.let { { Text(it) } },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.labelMedium,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = fieldColors,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pc_port_input")
                    )
                }

                if (protocol == RemoteProtocol.PULSEDECK_WS) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !useTls,
                            onClick = {
                                useTls = false
                                if (port == "443") {
                                    port = RemoteProtocol.PULSEDECK_WS.defaultPort.toString()
                                    portError = null
                                }
                            },
                            label = { Text("Локально (IP / ws://)", maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("mode_ws_chip")
                        )
                        FilterChip(
                            selected = useTls,
                            onClick = {
                                useTls = true
                                if (port == RemoteProtocol.PULSEDECK_WS.defaultPort.toString()) {
                                    port = "443"
                                    portError = null
                                }
                            },
                            label = { Text("Интернет (wss://)", maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.tertiary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("toggle_tls_chip")
                        )
                    }
                }

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.field_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pc_password_input")
                )

                OutlinedTextField(
                    value = mac,
                    onValueChange = {
                        mac = it.uppercase()
                        macError = null
                    },
                    label = { Text(stringResource(R.string.field_mac_address)) },
                    placeholder = { Text("AA:BB:CC:DD:EE:FF") },
                    isError = macError != null,
                    supportingText = macError?.let { { Text(it) } },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.labelMedium,
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pc_mac_input")
                )

                Text(
                    text = stringResource(R.string.field_default_mode),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ControlMode.entries.forEach { mode ->
                        FilterChip(
                            selected = defaultMode == mode,
                            onClick = { defaultMode = mode },
                            label = { Text(mode.displayName, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.field_quality),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StreamQuality.entries.forEach { q ->
                        FilterChip(
                            selected = quality == q,
                            onClick = { quality = q },
                            label = { Text(q.displayName, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.secondary
                            )
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.field_target_fps),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(30, 60, 90, 120, 144).forEach { fps ->
                        FilterChip(
                            selected = targetFps == fps,
                            onClick = { targetFps = fps },
                            label = { Text("$fps FPS", maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.tertiary
                            )
                        )
                    }
                }

                if (presets.isNotEmpty()) {
                    Text(
                        text = "Пресет контроллера",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        presets.forEach { p ->
                            FilterChip(
                                selected = selectedPresetId == p.id,
                                onClick = { selectedPresetId = p.id },
                                label = { Text(p.name, maxLines = 1) }
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dialog_cancel_button")
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedName = name.trim()
                    val trimmedIp = ip.trim()
                    val trimmedPort = port.trim()
                    val trimmedMac = mac.trim()

                    nameError = if (trimmedName.isEmpty()) errName else null
                    ipError = if (!NetworkValidators.isValidHost(trimmedIp)) errIp else null
                    portError = if (!NetworkValidators.isValidPort(trimmedPort)) errPort else null
                    macError = if (!NetworkValidators.isValidMac(trimmedMac)) errMac else null

                    if (nameError == null && ipError == null && portError == null && macError == null) {
                        val isPlainIp = NetworkValidators.isIpv4(trimmedIp)
                        val effectiveUseTls = protocol == RemoteProtocol.PULSEDECK_WS && useTls && !isPlainIp
                        val parsedPort = trimmedPort.toInt()
                        val effectivePort = if (!effectiveUseTls && parsedPort == 443 && isPlainIp) {
                            RemoteProtocol.PULSEDECK_WS.defaultPort
                        } else {
                            parsedPort
                        }
                        onSave(
                            PcProfileEntity(
                                id = initial?.id ?: 0L,
                                name = trimmedName,
                                ipAddress = trimmedIp,
                                port = effectivePort,
                                protocol = protocol.name,
                                macAddress = trimmedMac,
                                password = password,
                                defaultControlMode = defaultMode.name,
                                targetQuality = quality.name,
                                targetFps = targetFps,
                                presetId = selectedPresetId,
                                lastConnectedAt = initial?.lastConnectedAt ?: 0L,
                                lastLatencyMs = initial?.lastLatencyMs ?: -1,
                                useTls = effectiveUseTls,
                                hostId = initial?.hostId ?: "",
                                tailscaleIp = initial?.tailscaleIp ?: "",
                                autoWake = initial?.autoWake ?: false
                            )
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.testTag("dialog_save_pc_button")
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    )
}

@Composable
fun LanScannerDialog(
    localIp: String?,
    isScanning: Boolean,
    progress: Float,
    hosts: List<DiscoveredHost>,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onAddHost: (DiscoveredHost) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {
            if (isScanning) onStopScan()
            onDismiss()
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Radar,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = "Поиск ПК в Wi-Fi",
                        style = MaterialTheme.typography.titleLarge
                    )
                }
                IconButton(
                    onClick = {
                        if (isScanning) onStopScan()
                        onDismiss()
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_close)
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Router,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = localIp?.let { "Ваш IP: $it (порты 8765, 5900)" }
                            ?: "Локальная сеть не обнаружена",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (isScanning) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = MaterialTheme.colorScheme.secondary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                    Text(
                        text = "Сканирование подсети: ${(progress * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                if (hosts.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isScanning) {
                                "Ищем запущенные хосты PulseDeck и VNC…"
                            } else {
                                "Нажмите «Начать поиск», чтобы просканировать вашу локальную сеть на открытые порты 8765 и 5900."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        hosts.forEach { host ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f),
                                        RoundedCornerShape(14.dp)
                                    )
                                    .clickable { onAddHost(host) }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        text = "${host.ipAddress}:${host.port}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "${host.protocol.displayName} • ${host.latencyMs} мс",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = stringResource(R.string.action_add_pc),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    if (isScanning) onStopScan()
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.cd_close))
            }
        },
        confirmButton = {
            Button(
                onClick = { if (isScanning) onStopScan() else onStartScan() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isScanning) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondary,
                    contentColor = if (isScanning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSecondary
                ),
                modifier = Modifier.testTag("lan_scan_toggle_button")
            ) {
                Text(
                    text = if (isScanning) stringResource(R.string.action_stop_scan) else "Начать поиск"
                )
            }
        }
    )
}
