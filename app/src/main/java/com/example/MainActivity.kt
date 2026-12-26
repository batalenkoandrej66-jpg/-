package com.example

import android.app.PictureInPictureParams
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Gamepad
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.PcProfileEntity
import com.example.di.AppContainer
import com.example.ui.components.AddEditPcDialog
import com.example.ui.components.ConsoleBackdrop
import com.example.ui.components.LanScannerDialog
import com.example.ui.screens.ControlsScreen
import com.example.ui.screens.HostSetupScreen
import com.example.ui.screens.PcHubScreen
import com.example.ui.screens.RemoteStreamScreen
import com.example.ui.theme.PulseDeckTheme
import com.example.ui.viewmodel.ControlsViewModel
import com.example.ui.viewmodel.PcHubViewModel
import com.example.ui.viewmodel.PendingDownloadFile
import com.example.ui.viewmodel.RemoteSessionViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class HubTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
) {
    PCS(R.string.nav_pcs, Icons.Rounded.Computer, Icons.Outlined.Computer, "nav_pcs"),
    CONTROLS(R.string.nav_controls, Icons.Rounded.Gamepad, Icons.Outlined.Gamepad, "nav_controls"),
    SETUP(R.string.nav_setup, Icons.Rounded.Terminal, Icons.Outlined.Terminal, "nav_setup")
}

class MainActivity : ComponentActivity() {

    private lateinit var container: AppContainer
    private val inPipMode = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        container = AppContainer(applicationContext)

        setContent {
            PulseDeckTheme {
                PulseDeckApp(
                    container = container,
                    isInPip = inPipMode.value,
                    onEnterPip = { enterMiniWindowPip() },
                    onSetStreamMode = { active -> applyStreamWindowMode(active) }
                )
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPipMode.value = isInPictureInPictureMode
    }

    private fun enterMiniWindowPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            }
        }
    }

    private fun applyStreamWindowMode(active: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (active) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            runCatching {
                val activeDisplay = window.decorView.display ?: return@runCatching
                val bestMode = activeDisplay.supportedModes
                    .filter {
                        it.physicalWidth == activeDisplay.mode.physicalWidth &&
                            it.physicalHeight == activeDisplay.mode.physicalHeight
                    }
                    .maxByOrNull { it.refreshRate }
                    ?: activeDisplay.supportedModes.maxByOrNull { it.refreshRate }
                if (bestMode != null) {
                    val attrs = window.attributes
                    attrs.preferredDisplayModeId = bestMode.modeId
                    window.attributes = attrs
                }
            }
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            runCatching {
                val attrs = window.attributes
                attrs.preferredDisplayModeId = 0
                window.attributes = attrs
            }
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
private fun PulseDeckApp(
    container: AppContainer,
    isInPip: Boolean,
    onEnterPip: () -> Unit,
    onSetStreamMode: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val hubViewModel: PcHubViewModel = viewModel(
        factory = PcHubViewModel.Factory(container.repository, container.networkTools)
    )
    val controlsViewModel: ControlsViewModel = viewModel(
        factory = ControlsViewModel.Factory(container.repository)
    )
    val sessionViewModel: RemoteSessionViewModel = viewModel(
        factory = RemoteSessionViewModel.Factory(
            container.repository,
            container.okHttpClient,
            container.appContext
        )
    )

    val hubState by hubViewModel.uiState.collectAsStateWithLifecycle()
    val controlsState by controlsViewModel.uiState.collectAsStateWithLifecycle()
    val sessionState by sessionViewModel.uiState.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(HubTab.PCS) }
    var editingProfile by remember { mutableStateOf<PcProfileEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showLanScanner by remember { mutableStateOf(false) }
    var inStream by remember { mutableStateOf(false) }
    var pendingSaveFile by remember { mutableStateOf<PendingDownloadFile?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // SAF OpenDocument для отправки файла на ПК (без разрешений на хранилище)
    val uploadPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val filePair = withContext(Dispatchers.IO) {
                    val name = queryFileName(context, uri) ?: "upload_${System.currentTimeMillis()}"
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes != null) name to bytes else null
                }
                if (filePair != null) {
                    sessionViewModel.uploadFileToPc(filePair.first, filePair.second)
                }
            }
        }
    }

    // SAF CreateDocument для сохранения файла с ПК на телефон (без разрешений на хранилище)
    val downloadSaver = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val pending = pendingSaveFile
        pendingSaveFile = null
        if (uri != null && pending != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(pending.bytes) }
                }
            }
        }
    }

    LaunchedEffect(sessionViewModel) {
        sessionViewModel.downloadReady.collect { pending ->
            pendingSaveFile = pending
            downloadSaver.launch(pending.fileName)
        }
    }

    LaunchedEffect(sessionViewModel) {
        sessionViewModel.clipboardToPhone.collect { text ->
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("PulseDeck", text))
        }
    }

    LaunchedEffect(hubViewModel) {
        hubViewModel.toastMessage.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }
    LaunchedEffect(controlsViewModel) {
        controlsViewModel.toastMessage.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }

    LaunchedEffect(inStream) {
        onSetStreamMode(inStream)
    }

    DisposableEffect(Unit) {
        onDispose { onSetStreamMode(false) }
    }

    if (inStream) {
        RemoteStreamScreen(
            state = sessionState,
            telemetryFlow = sessionViewModel.telemetry,
            isInPip = isInPip,
            onAttachVideoSurface = sessionViewModel::attachVideoSurface,
            onInput = sessionViewModel::sendInput,
            onResetInputs = sessionViewModel::resetAllInputs,
            onControlModeChange = sessionViewModel::setControlMode,
            onToggleEditLayout = sessionViewModel::toggleEditLayoutMode,
            onAddCustomButton = sessionViewModel::addCustomButton,
            onUpdateCustomButton = sessionViewModel::updateCustomButton,
            onMoveCustomButton = sessionViewModel::moveCustomButton,
            onDeleteCustomButton = sessionViewModel::deleteCustomButton,
            onApplyCustomTemplate = sessionViewModel::applyCustomTemplate,
            onToggleMouseMode = sessionViewModel::toggleMouseMode,
            onSetScaleMode = sessionViewModel::setScaleMode,
            onSetZoomPan = sessionViewModel::setZoomPan,
            onResetZoom = sessionViewModel::resetZoom,
            onSetDrawerOpen = sessionViewModel::setDrawerOpen,
            onSelectDrawerTab = sessionViewModel::selectDrawerTab,
            onToggleShortcuts = sessionViewModel::toggleShortcutsBar,
            onOpacityChange = sessionViewModel::updateOverlayOpacity,
            onScaleChange = sessionViewModel::updateControlScale,
            onQualityChange = sessionViewModel::updateQuality,
            onCustomParamsChange = sessionViewModel::updateCustomStreamParams,
            onFpsChange = sessionViewModel::updateTargetFps,
            onTrueColorChange = sessionViewModel::toggleTrueColor,
            onCodecModeChange = sessionViewModel::updateCodecMode,
            onTransportModeChange = sessionViewModel::updateTransportMode,
            onBitrateChange = sessionViewModel::updateBitrateMbps,
            onRequestIdr = sessionViewModel::requestKeyframe,
            onAdaptiveAntiOcclusionChange = sessionViewModel::toggleAdaptiveAntiOcclusion,
            onSwitchMonitor = sessionViewModel::switchMonitor,
            onSetResolution = sessionViewModel::setResolution,
            onRestoreResolution = sessionViewModel::restoreResolution,
            onEnterMiniWindow = onEnterPip,
            onSendUnicodeText = sessionViewModel::sendUnicodeText,
            onSendChat = sessionViewModel::sendChatMessage,
            onToggleAudio = sessionViewModel::toggleAudio,
            onAudioVolumeChange = sessionViewModel::setAudioVolume,
            onTogglePrivacy = sessionViewModel::togglePrivacy,
            onToggleInputLock = sessionViewModel::toggleInputLock,
            onCopyFromPc = sessionViewModel::requestClipboardFromPc,
            onPasteToPc = {
                val cm = context.getSystemService(ClipboardManager::class.java)
                val txt = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                if (txt.isNotEmpty()) {
                    sessionViewModel.sendClipboardToPc(txt)
                }
            },
            onRefreshFiles = sessionViewModel::requestFileList,
            onPickUploadFile = { uploadPicker.launch(arrayOf("*/*")) },
            onDownloadFile = sessionViewModel::requestFileDownload,
            onSystemAction = sessionViewModel::triggerSystemAction,
            onConfirmSystemAction = sessionViewModel::confirmPendingSystemAction,
            onDismissSystemConfirm = sessionViewModel::dismissSystemConfirm,
            onClearNotice = sessionViewModel::clearNotice,
            onRetry = sessionViewModel::retryConnection,
            onExit = {
                sessionViewModel.endSession()
                inStream = false
            }
        )
    } else {
        if (showAddDialog) {
            AddEditPcDialog(
                initial = editingProfile,
                presets = hubState.presets,
                onDismiss = {
                    showAddDialog = false
                    editingProfile = null
                },
                onSave = { profile ->
                    hubViewModel.saveProfile(profile)
                    showAddDialog = false
                    editingProfile = null
                }
            )
        }

        if (showLanScanner) {
            LanScannerDialog(
                localIp = hubState.localDeviceIp,
                isScanning = hubState.isScanningLan,
                progress = hubState.scanProgress,
                hosts = hubState.discoveredHosts,
                onStartScan = hubViewModel::startLanScan,
                onStopScan = hubViewModel::stopLanScan,
                onAddHost = { host -> hubViewModel.addDiscoveredHost(host) },
                onDismiss = { showLanScanner = false }
            )
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 700.dp

            ConsoleBackdrop(modifier = Modifier.fillMaxSize()) {
                Scaffold(
                    containerColor = Color.Transparent,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                    bottomBar = {
                        if (!useRail) {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                                tonalElevation = 0.dp
                            ) {
                                HubTab.entries.forEach { tab ->
                                    val selected = currentTab == tab
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { currentTab = tab },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = stringResource(tab.labelRes)
                                            )
                                        },
                                        label = { Text(stringResource(tab.labelRes)) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                        ),
                                        modifier = Modifier.testTag(tab.tag)
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (useRail) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                            ) {
                                HubTab.entries.forEach { tab ->
                                    val selected = currentTab == tab
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { currentTab = tab },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = stringResource(tab.labelRes)
                                            )
                                        },
                                        label = { Text(stringResource(tab.labelRes)) },
                                        colors = NavigationRailItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                        ),
                                        modifier = Modifier.testTag(tab.tag)
                                    )
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                            Crossfade(targetState = currentTab, label = "tab_fade") { tab ->
                                when (tab) {
                                    HubTab.PCS -> PcHubScreen(
                                        state = hubState,
                                        isExpanded = useRail,
                                        onAddClick = {
                                            editingProfile = null
                                            showAddDialog = true
                                        },
                                        onScanClick = {
                                            hubViewModel.refreshLocalIp()
                                            showLanScanner = true
                                        },
                                        onOpenSetupGuide = { currentTab = HubTab.SETUP },
                                        onConnect = { profile ->
                                            sessionViewModel.startSession(profile)
                                            inStream = true
                                        },
                                        onPing = hubViewModel::pingProfile,
                                        onPingAll = hubViewModel::pingAllProfiles,
                                        onWakeOnLan = hubViewModel::sendWakeOnLan,
                                        onEdit = { profile ->
                                            editingProfile = profile
                                            showAddDialog = true
                                        },
                                        onDelete = hubViewModel::deleteProfile,
                                        onClearHistory = hubViewModel::clearSessionHistory
                                    )

                                    HubTab.CONTROLS -> ControlsScreen(
                                        state = controlsState,
                                        onSelectPreset = controlsViewModel::selectPreset,
                                        onUpdatePreset = controlsViewModel::updatePreset,
                                        onCreatePreset = controlsViewModel::createPreset,
                                        onDeletePreset = controlsViewModel::deletePreset
                                    )

                                    HubTab.SETUP -> HostSetupScreen(
                                        localDeviceIp = hubState.localDeviceIp,
                                        onCopied = { msg ->
                                            scope.launch { snackbarHostState.showSnackbar(msg) }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun queryFileName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()
