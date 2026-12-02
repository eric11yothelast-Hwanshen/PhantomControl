package pc.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.launch
import pc.core.ApkUploadSession
import pc.core.ClipboardSyncService
import pc.core.CommandRouter
import pc.core.DesktopSettings
import pc.core.DesktopSettingsStore
import pc.core.DeviceManager
import pc.core.FileDownloadAssembler
import pc.core.FileTransferService
import pc.core.FocusSession
import pc.core.KeyMapperService
import pc.core.LogcatBuffer
import pc.core.LogcatService
import pc.core.PcServer
import pc.core.ProcessControlService
import pc.core.RouterSceneCommandGateway
import pc.core.SceneConfigStore
import pc.core.SceneEngine
import pc.core.ServerConfigStore
import pc.core.TelemetryStore
import pc.core.TokenStore
import pc.core.VDisplayManager
import pc.core.WakelockHunterService

private enum class AppPage(
    val labelKey: String,
    val subtitleKey: String,
    val icon: ImageVector,
    val showSharedHeader: Boolean = true,
) {
    DASHBOARD("nav_dashboard", "subtitle_dashboard", Icons.Rounded.Dashboard, showSharedHeader = false),
    SCENES("nav_scenes", "subtitle_scenes", Icons.Rounded.AutoAwesome),
    PROCESSES("nav_processes", "subtitle_processes", Icons.Rounded.Memory),
    MAINTENANCE("nav_maintenance", "subtitle_maintenance", Icons.Rounded.Build),
    LOGCAT("nav_logcat", "subtitle_logcat", Icons.Rounded.Terminal),
    CLIPBOARD("nav_clipboard", "subtitle_clipboard", Icons.Rounded.ContentPaste),
    FOCUS("nav_focus", "subtitle_focus", Icons.Rounded.Timer),
    FILES("nav_files", "subtitle_files", Icons.Rounded.Folder),
    KEYMAPPER("nav_key_mapper", "subtitle_key_mapper", Icons.Rounded.Keyboard),
    VDISPLAY("nav_virtual_display", "subtitle_virtual_display", Icons.Rounded.Cast),
    WAKELOCK("nav_wakelock", "subtitle_wakelock", Icons.Rounded.BatteryAlert),
    SETTINGS("nav_settings", "subtitle_settings", Icons.Rounded.Settings),
    ABOUT("nav_about", "subtitle_about", Icons.Rounded.Info),
}

/**
 * 幻控 PhantomControl 桌面戰情室主視窗：
 * - 視窗標題唯一顯示應用程式名稱（頂欄與內容區不重複顯示）。
 * - 左側導覽列採用 `material-icons-extended` 真實語意圖示。
 * - 頁面切換、字級縮放與視覺規範統一由 [PhantomDesignTokens] 與 [DesktopSettingsStore] 控制。
 */
fun main() = application {
    val configStore = remember { ServerConfigStore() }
    var config by remember { mutableStateOf(configStore.loadOrCreate()) }
    val desktopSettingsStore = remember { DesktopSettingsStore() }
    var desktopSettings by remember { mutableStateOf(desktopSettingsStore.loadOrCreate()) }
    remember(desktopSettings.language) {
        DesktopStrings.setLanguage(AppLanguage.fromCode(desktopSettings.language))
        true
    }
    val tokenStore = remember { TokenStore() }
    var token by remember { mutableStateOf(tokenStore.getOrCreateToken()) }
    val deviceManager = remember { DeviceManager() }
    val commandRouter = remember { CommandRouter(deviceManager) }
    val telemetryStore = remember { TelemetryStore(realtimeCapacity = desktopSettings.telemetryMaxPoints) }
    val logcatBuffer = remember { LogcatBuffer(capacityPerSubscription = desktopSettings.logcatMaxLines) }
    val fileDownloadAssembler = remember { FileDownloadAssembler() }
    val fileTransferService = remember { FileTransferService(deviceManager, commandRouter, fileDownloadAssembler) }
    val vDisplayManager = remember { VDisplayManager() }
    val windowsHotkeyManager = remember { WindowsHotkeyManager() }
    val keyMapperService = remember {
        KeyMapperService(
            commandRouter = commandRouter,
            sendPcMediaKey = { action ->
                if (desktopSettings.globalHotkeysEnabled) windowsHotkeyManager.sendMediaKey(action) else false
            },
        )
    }
    val clipboardMonitor = remember { DesktopClipboardMonitor() }
    val sceneGateway = remember { RouterSceneCommandGateway(deviceManager, commandRouter) }
    val clipboardSyncService = remember {
        ClipboardSyncService(
            gateway = sceneGateway,
            writeDesktopClipboard = { text -> clipboardMonitor.writeText(text) },
        )
    }
    val mdnsAdvertiser = remember { pc.core.MdnsAdvertiser() }
    val serverName = remember { pc.core.LocalNetworkInfo.getHostDisplayName() }
    val server = remember {
        PcServer(
            tokenStore = tokenStore,
            deviceManager = deviceManager,
            commandRouter = commandRouter,
            telemetryStore = telemetryStore,
            logcatBuffer = logcatBuffer,
            config = config,
            heartbeatIntervalMs = desktopSettings.heartbeatIntervalSec * 1_000L,
            onClipboardChanged = { evt -> clipboardSyncService.onDeviceClipboardChanged(evt) },
            onKeyPressed = { evt -> keyMapperService.onDeviceKeyPressed(evt) },
            onAgentChunk = { chunk -> fileDownloadAssembler.onChunk(chunk) },
            onAgentChunkEnd = { end -> fileDownloadAssembler.onChunkEnd(end) },
            mdnsAdvertiser = mdnsAdvertiser,
            serverNameProvider = { serverName },
        )
    }
    val sceneConfigStore = remember { SceneConfigStore() }
    var scenesConfig by remember { mutableStateOf(sceneConfigStore.loadOrCreate()) }
    val sceneEngine = remember { SceneEngine(sceneGateway) }
    val focusSession = remember { FocusSession(sceneGateway) }
    val processService = remember { ProcessControlService(commandRouter) }
    val wakelockService = remember { WakelockHunterService(commandRouter, processService) }
    val apkUploadSession = remember { ApkUploadSession(deviceManager, commandRouter) }
    val logcatService = remember { LogcatService(commandRouter, logcatBuffer) }
    val processWatcher = remember { ForegroundProcessWatcher() }
    val appScope = rememberCoroutineScope()

    var running by remember { mutableStateOf(false) }
    var startError by remember { mutableStateOf<String?>(null) }
    var lanAddresses by remember { mutableStateOf(pc.core.LocalNetworkInfo.listLanIpv4Addresses()) }

    fun applyDesktopSettings(updated: DesktopSettings) {
        val clean = updated.normalized()
        desktopSettings = clean
        desktopSettingsStore.save(clean)
        DesktopStrings.setLanguage(AppLanguage.fromCode(clean.language))
        telemetryStore.updateMaxPoints(clean.telemetryMaxPoints)
        logcatBuffer.updateCapacity(clean.logcatMaxLines)
        val updatedCfg = config.copy(
            port = clean.serverPort,
            listenHost = clean.listenHost,
            scrcpyPath = clean.scrcpyPath,
            language = clean.language,
        )
        if (updatedCfg != config) {
            config = updatedCfg
            configStore.save(updatedCfg)
        }
        appScope.launch { clipboardSyncService.setEnabled(clean.clipboardSyncEnabled) }
    }

    fun tryStartServer() {
        lanAddresses = pc.core.LocalNetworkInfo.listLanIpv4Addresses()
        val result = runCatching { server.start(wait = false) }
        if (result.isSuccess) {
            running = true
            startError = null
        } else {
            running = false
            startError = server.lastStartError ?: result.exceptionOrNull()?.message
                ?: DesktopStrings.get("topbar_server_start_failed")
        }
    }

    DisposableEffect(Unit) {
        if (desktopSettings.autoStartServer) {
            tryStartServer()
        }
        focusSession.startTicker(appScope)
        processWatcher.start(
            scope = appScope,
            watchProcessNames = { scenesConfig.autoTrigger.processNames },
            isEnabled = { scenesConfig.autoTrigger.enabled },
            onMatchChanged = { matched ->
                if (matched != null) {
                    val target = scenesConfig.scenes.firstOrNull { it.id == scenesConfig.autoTrigger.targetSceneId }
                        ?: scenesConfig.scenes.firstOrNull()
                    if (target != null && sceneEngine.state.value.activeScene == null) {
                        sceneEngine.activate(target, triggeredByProcess = matched)
                    }
                } else if (sceneEngine.state.value.triggeredByProcess != null) {
                    sceneEngine.stop()
                }
            },
        )
        clipboardMonitor.start(
            scope = appScope,
            isEnabled = { clipboardSyncService.state.value.enabled },
            onChanged = { text -> clipboardSyncService.onDesktopClipboardChanged(text) },
        )
        onDispose {
            focusSession.stopTicker()
            clipboardMonitor.stop()
            processWatcher.stop()
            server.stop()
            running = false
        }
    }

    val windowIcon = remember { AppBranding.loadAppIconPainter() }
    val currentLanguage by DesktopStrings.languageFlow.collectAsState()
    val windowState = rememberWindowState(
        width = if (desktopSettings.rememberWindowBounds) desktopSettings.windowWidthDp.dp else 1220.dp,
        height = if (desktopSettings.rememberWindowBounds) desktopSettings.windowHeightDp.dp else 780.dp,
    )

    Window(
        onCloseRequest = {
            if (desktopSettings.rememberWindowBounds) {
                desktopSettingsStore.save(
                    desktopSettings.copy(
                        windowWidthDp = windowState.size.width.value.toInt(),
                        windowHeightDp = windowState.size.height.value.toInt(),
                    ),
                )
            }
            focusSession.stopTicker()
            clipboardMonitor.stop()
            processWatcher.stop()
            server.stop()
            exitApplication()
        },
        title = DesktopStrings.get("app_window_title", language = currentLanguage),
        icon = windowIcon,
        state = windowState,
    ) {
        val devices by deviceManager.devices.collectAsState()
        val histories by telemetryStore.histories.collectAsState()
        val sceneState by sceneEngine.state.collectAsState()
        val currentProcess by processWatcher.currentProcess.collectAsState()
        val clipboardState by clipboardSyncService.state.collectAsState()
        val focusState by focusSession.state.collectAsState()
        var currentPage by remember { mutableStateOf(AppPage.DASHBOARD) }
        var showToken by remember { mutableStateOf(false) }
        var showQrDialog by remember { mutableStateOf(false) }
        val connectedDeviceCount = remember(devices) {
            devices.count { it.status == pc.core.DeviceStatus.ONLINE }
        }
        val themeMode = DesktopThemeMode.fromCode(desktopSettings.themeMode)
        val reduceMotion = desktopSettings.reduceMotion
        val baseDensity = LocalDensity.current
        val scaledDensity = remember(baseDensity, desktopSettings.fontScale) {
            Density(baseDensity.density, fontScale = baseDensity.fontScale * desktopSettings.fontScale)
        }

        CompositionLocalProvider(LocalDensity provides scaledDensity) {
            PhantomDesktopTheme(themeMode = themeMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        ServerTopBar(
                            running = running,
                            startError = startError,
                            lanAddresses = lanAddresses,
                            port = config.port,
                            connectedDeviceCount = connectedDeviceCount,
                            token = token,
                            showToken = showToken,
                            currentLanguage = currentLanguage,
                            themeMode = themeMode,
                            reduceMotion = reduceMotion,
                            onCycleLanguage = {
                                val next = when (currentLanguage) {
                                    AppLanguage.SYSTEM -> AppLanguage.ZH_TW
                                    AppLanguage.ZH_TW -> AppLanguage.EN
                                    AppLanguage.EN -> AppLanguage.SYSTEM
                                }
                                applyDesktopSettings(desktopSettings.copy(language = next.code))
                            },
                            onToggleTheme = {
                                val nextTheme = if (themeMode == DesktopThemeMode.DARK) "light" else "dark"
                                applyDesktopSettings(desktopSettings.copy(themeMode = nextTheme))
                            },
                            onToggleReduceMotion = {
                                applyDesktopSettings(desktopSettings.copy(reduceMotion = !reduceMotion))
                            },
                            onToggleShowToken = { showToken = !showToken },
                            onShowQr = {
                                lanAddresses = pc.core.LocalNetworkInfo.listLanIpv4Addresses()
                                showQrDialog = true
                            },
                            onToggleServer = {
                                if (running) {
                                    server.stop()
                                    running = false
                                    startError = null
                                } else {
                                    tryStartServer()
                                }
                            },
                        )
                    if (showQrDialog) {
                        QrPairingDialog(
                            serverName = serverName,
                            lanAddresses = lanAddresses,
                            port = config.port,
                            token = token,
                            onDismiss = { showQrDialog = false },
                        )
                    }
                    val healthBannerState = remember(running, startError, connectedDeviceCount, lanAddresses) {
                        DesktopHealthBannerResolver.resolve(
                            serverRunning = running,
                            startError = startError,
                            connectedDeviceCount = connectedDeviceCount,
                            hasLanAddress = lanAddresses.isNotEmpty(),
                        )
                    }
                    DesktopConnectionHealthBanner(
                        state = healthBannerState,
                        onStartServer = ::tryStartServer,
                        onShowPairingQr = {
                            lanAddresses = pc.core.LocalNetworkInfo.listLanIpv4Addresses()
                            showQrDialog = true
                        },
                    )
                    HorizontalDivider()
                    Row(modifier = Modifier.fillMaxSize()) {
                        NavigationRail(
                            modifier = Modifier
                                .fillMaxHeight()
                                .width(104.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            AppPage.entries.forEach { page ->
                                val label = DesktopStrings.s(page.labelKey)
                                NavigationRailItem(
                                    selected = currentPage == page,
                                    onClick = { currentPage = page },
                                    icon = { Icon(page.icon, contentDescription = label) },
                                    label = { Text(label, maxLines = 1) },
                                )
                            }
                        }
                        VerticalDivider()
                        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            AnimatedContent(
                                targetState = currentPage,
                                transitionSpec = {
                                    if (reduceMotion) {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    } else {
                                        fadeIn(PhantomDesignTokens.pageSpring()) togetherWith
                                            fadeOut(PhantomDesignTokens.pageSpring())
                                    }
                                },
                            ) { page ->
                                Column(modifier = Modifier.fillMaxSize()) {
                                    if (page.showSharedHeader) {
                                        PageIntroBanner(
                                            titleKey = page.labelKey,
                                            subtitleKey = page.subtitleKey,
                                        )
                                        HorizontalDivider()
                                    }
                                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                        when (page) {
                                            AppPage.DASHBOARD -> DashboardScreen(
                                                devices = devices,
                                                histories = histories,
                                            )

                                            AppPage.SCENES -> ScenePanel(
                                                config = scenesConfig,
                                                engineState = sceneState,
                                                currentForegroundProcess = currentProcess,
                                                onActivateScene = { scene ->
                                                    appScope.launch { sceneEngine.activate(scene) }
                                                },
                                                onStopScene = {
                                                    appScope.launch { sceneEngine.stop() }
                                                },
                                                onToggleAutoTrigger = { enabled ->
                                                    val updated = scenesConfig.copy(
                                                        autoTrigger = scenesConfig.autoTrigger.copy(enabled = enabled),
                                                    )
                                                    scenesConfig = updated
                                                    sceneConfigStore.save(updated)
                                                },
                                                onUpdateFreezePackages = { sceneId, packages ->
                                                    val updated = scenesConfig.copy(
                                                        scenes = scenesConfig.scenes.map { s ->
                                                            if (s.id == sceneId) s.copy(freezePackages = packages) else s
                                                        },
                                                    )
                                                    scenesConfig = updated
                                                    sceneConfigStore.save(updated)
                                                },
                                            )

                                            AppPage.PROCESSES -> ProcessPanel(
                                                devices = devices,
                                                processService = processService,
                                            )

                                            AppPage.MAINTENANCE -> MaintenancePanel(
                                                devices = devices,
                                                apkUploadSession = apkUploadSession,
                                            )

                                            AppPage.LOGCAT -> LogcatScreen(
                                                devices = devices,
                                                logcatService = logcatService,
                                            )

                                            AppPage.CLIPBOARD -> ClipboardPanel(
                                                state = clipboardState,
                                                onToggleEnabled = { enabled ->
                                                    appScope.launch { clipboardSyncService.setEnabled(enabled) }
                                                },
                                            )

                                            AppPage.FOCUS -> FocusPanel(
                                                state = focusState,
                                                onStart = { appScope.launch { focusSession.start() } },
                                                onPause = { focusSession.pause() },
                                                onReset = { appScope.launch { focusSession.reset() } },
                                                onUpdateWhitelist = { focusSession.updateWhitelist(it) },
                                            )

                                            AppPage.FILES -> FileExplorerPanel(
                                                devices = devices,
                                                fileService = fileTransferService,
                                            )

                                            AppPage.KEYMAPPER -> KeyMapperPanel(
                                                devices = devices,
                                                keyMapperService = keyMapperService,
                                            )

                                            AppPage.VDISPLAY -> VDisplayPanel(
                                                devices = devices,
                                                commandRouter = commandRouter,
                                                vDisplayManager = vDisplayManager,
                                                scrcpyPath = config.scrcpyPath,
                                                onUpdateScrcpyPath = { newPath ->
                                                    val updated = config.copy(scrcpyPath = newPath)
                                                    config = updated
                                                    configStore.save(updated)
                                                },
                                            )

                                            AppPage.WAKELOCK -> WakelockPanel(
                                                devices = devices,
                                                wakelockService = wakelockService,
                                            )

                                            AppPage.SETTINGS -> SettingsPanel(
                                                settings = desktopSettings,
                                                lanAddresses = lanAddresses,
                                                onUpdateSettings = { applyDesktopSettings(it) },
                                                onRegenerateToken = {
                                                    token = tokenStore.regenerateToken()
                                                },
                                                onResetDefaults = {
                                                    applyDesktopSettings(desktopSettingsStore.resetToDefaults())
                                                },
                                            )

                                            AppPage.ABOUT -> AboutPanel(
                                                updateChannel = desktopSettings.updateChannel,
                                                onExitForInstaller = {
                                                    focusSession.stopTicker()
                                                    clipboardMonitor.stop()
                                                    processWatcher.stop()
                                                    server.stop()
                                                    exitApplication()
                                                },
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
        }
    }
}

@Composable
private fun ServerTopBar(
    running: Boolean,
    startError: String?,
    lanAddresses: List<pc.core.LanAddress>,
    port: Int,
    connectedDeviceCount: Int,
    token: String,
    showToken: Boolean,
    currentLanguage: AppLanguage,
    themeMode: DesktopThemeMode,
    reduceMotion: Boolean,
    onCycleLanguage: () -> Unit,
    onToggleTheme: () -> Unit,
    onToggleReduceMotion: () -> Unit,
    onToggleShowToken: () -> Unit,
    onShowQr: () -> Unit,
    onToggleServer: () -> Unit,
) {
    val primaryIp = lanAddresses.firstOrNull()?.ipv4
    val deviceSummary = if (connectedDeviceCount > 0) {
        DesktopStrings.s("topbar_devices_connected", connectedDeviceCount)
    } else {
        DesktopStrings.s("topbar_no_devices")
    }
    val langLabel = when (currentLanguage) {
        AppLanguage.SYSTEM -> DesktopStrings.s("lang_system")
        AppLanguage.ZH_TW -> DesktopStrings.s("lang_zh_tw")
        AppLanguage.EN -> DesktopStrings.s("lang_en")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = deviceSummary,
                style = MaterialTheme.typography.titleSmall,
                color = if (connectedDeviceCount > 0) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            when {
                startError != null -> {
                    Text(
                        text = startError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                running && primaryIp != null -> {
                    Text(
                        text = DesktopStrings.s("topbar_lan_hint", primaryIp, port),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                running -> {
                    Text(
                        text = DesktopStrings.s("topbar_no_lan_ip", port),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                else -> {
                    Text(
                        text = DesktopStrings.s("topbar_server_stopped"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showToken) {
                SelectionContainer {
                    Text(
                        text = token,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            IconButton(onClick = onToggleTheme) {
                Icon(
                    imageVector = if (themeMode == DesktopThemeMode.DARK) {
                        Icons.Rounded.LightMode
                    } else {
                        Icons.Rounded.DarkMode
                    },
                    contentDescription = DesktopStrings.s(
                        if (themeMode == DesktopThemeMode.DARK) "theme_light" else "theme_dark",
                    ),
                )
            }
            OutlinedButton(
                onClick = onCycleLanguage,
                shape = PhantomDesignTokens.ButtonShape,
            ) {
                Text("${DesktopStrings.s("term_language")}: $langLabel")
            }
            Button(
                onClick = onShowQr,
                shape = PhantomDesignTokens.ButtonShape,
            ) {
                Text(DesktopStrings.s("topbar_show_qr"))
            }
            OutlinedButton(
                onClick = onToggleShowToken,
                shape = PhantomDesignTokens.ButtonShape,
            ) {
                Text(DesktopStrings.s(if (showToken) "topbar_hide_token" else "topbar_show_token"))
            }
            if (running) {
                OutlinedButton(
                    onClick = onToggleServer,
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(DesktopStrings.s("topbar_stop_server"))
                }
            } else {
                Button(
                    onClick = onToggleServer,
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(DesktopStrings.s("topbar_start_server"))
                }
            }
        }
    }
}
