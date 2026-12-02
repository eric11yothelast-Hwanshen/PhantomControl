package pc.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.launch
import pc.core.ApkUploadSession
import pc.core.ClipboardSyncService
import pc.core.CommandRouter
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

private enum class AppPage(val label: String) {
    DASHBOARD("儀表板"),
    SCENES("場景"),
    PROCESSES("行程"),
    MAINTENANCE("維護"),
    LOGCAT("Logcat"),
    CLIPBOARD("剪貼簿"),
    FOCUS("專注"),
    FILES("檔案"),
    KEYMAPPER("按鍵"),
    VDISPLAY("副屏"),
    WAKELOCK("喚醒鎖"),
}

/**
 * 幻控 PhantomControl 桌面戰情室主視窗：
 * - 頂部伺服器狀態列（監聽位址、Token 檢視、啟動／停止）
 * - 左側導覽列（儀表板 / 場景 / 行程 / 維護 / Logcat / 剪貼簿 / 專注 / 檔案 / 按鍵 / 副屏 / 喚醒鎖）
 * - 主區域由 `desktop:core` 的 StateFlow 驅動即時刷新
 */
fun main() = application {
    val configStore = remember { ServerConfigStore() }
    var config by remember { mutableStateOf(configStore.loadOrCreate()) }
    val tokenStore = remember { TokenStore() }
    val token = remember { tokenStore.getOrCreateToken() }
    val deviceManager = remember { DeviceManager() }
    val commandRouter = remember { CommandRouter(deviceManager) }
    val telemetryStore = remember { TelemetryStore() }
    val logcatBuffer = remember { LogcatBuffer() }
    val fileDownloadAssembler = remember { FileDownloadAssembler() }
    val fileTransferService = remember { FileTransferService(deviceManager, commandRouter, fileDownloadAssembler) }
    val vDisplayManager = remember { VDisplayManager() }
    val windowsHotkeyManager = remember { WindowsHotkeyManager() }
    val keyMapperService = remember {
        KeyMapperService(
            commandRouter = commandRouter,
            sendPcMediaKey = { action -> windowsHotkeyManager.sendMediaKey(action) },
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
    val server = remember {
        PcServer(
            tokenStore = tokenStore,
            deviceManager = deviceManager,
            commandRouter = commandRouter,
            telemetryStore = telemetryStore,
            logcatBuffer = logcatBuffer,
            config = config,
            onClipboardChanged = { evt -> clipboardSyncService.onDeviceClipboardChanged(evt) },
            onKeyPressed = { evt -> keyMapperService.onDeviceKeyPressed(evt) },
            onAgentChunk = { chunk -> fileDownloadAssembler.onChunk(chunk) },
            onAgentChunkEnd = { end -> fileDownloadAssembler.onChunkEnd(end) },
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

    DisposableEffect(Unit) {
        server.start(wait = false)
        running = true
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

    Window(
        onCloseRequest = {
            focusSession.stopTicker()
            clipboardMonitor.stop()
            processWatcher.stop()
            server.stop()
            exitApplication()
        },
        title = "幻控 PhantomControl 戰情室",
        state = rememberWindowState(width = 1180.dp, height = 760.dp),
    ) {
        val devices by deviceManager.devices.collectAsState()
        val histories by telemetryStore.histories.collectAsState()
        val sceneState by sceneEngine.state.collectAsState()
        val currentProcess by processWatcher.currentProcess.collectAsState()
        val clipboardState by clipboardSyncService.state.collectAsState()
        val focusState by focusSession.state.collectAsState()
        var currentPage by remember { mutableStateOf(AppPage.DASHBOARD) }
        var showToken by remember { mutableStateOf(false) }

        MaterialTheme(colorScheme = darkColorScheme()) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    ServerTopBar(
                        running = running,
                        host = config.listenHost,
                        port = config.port,
                        token = token,
                        showToken = showToken,
                        onToggleShowToken = { showToken = !showToken },
                        onToggleServer = {
                            if (running) {
                                server.stop()
                                running = false
                            } else {
                                server.start(wait = false)
                                running = true
                            }
                        },
                    )
                    HorizontalDivider()
                    Row(modifier = Modifier.fillMaxSize()) {
                        NavigationRail(modifier = Modifier.fillMaxHeight().width(88.dp)) {
                            AppPage.entries.forEach { page ->
                                NavigationRailItem(
                                    selected = currentPage == page,
                                    onClick = { currentPage = page },
                                    icon = { Text(page.label.take(2)) },
                                    label = { Text(page.label) },
                                )
                            }
                        }
                        VerticalDivider()
                        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            when (currentPage) {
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
    host: String,
    port: Int,
    token: String,
    showToken: Boolean,
    onToggleShowToken: () -> Unit,
    onToggleServer: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "幻控 PhantomControl",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = if (running) "WS：ws://$host:$port/pc（API 僅限 127.0.0.1）" else "伺服器已停止",
                style = MaterialTheme.typography.bodySmall,
                color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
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
            OutlinedButton(onClick = onToggleShowToken) {
                Text(if (showToken) "隱藏 Token" else "顯示 Token")
            }
            if (running) {
                OutlinedButton(onClick = onToggleServer) {
                    Text("停止伺服器")
                }
            } else {
                Button(onClick = onToggleServer) {
                    Text("啟動伺服器")
                }
            }
        }
    }
}
