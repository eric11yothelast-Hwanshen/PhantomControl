package pc.agent

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import pc.agent.ui.PhantomAgentApp

/**
 * 幻控 Android Agent 主進入點。
 */
class MainActivity : ComponentActivity() {

    private lateinit var identity: DeviceIdentity
    private lateinit var settingsStore: AgentSettingsStore
    private lateinit var deviceInfoProvider: DeviceInfoProvider
    private lateinit var shizukuController: ShizukuController
    private lateinit var wiring: PcWiring
    private lateinit var telemetrySender: TelemetrySender
    private lateinit var logcatManager: LogcatSessionManager
    private lateinit var mediaKeyBridge: MediaKeySessionBridge

    private val deviceIdFlow = MutableStateFlow("載入中…")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        identity = DeviceIdentity.fromContext(this)
        settingsStore = AgentSettingsStore.fromContext(this)
        deviceInfoProvider = DeviceInfoProvider(this)
        shizukuController = ShizukuController(this)
        wiring = PcWiring(
            commandHandler = { req ->
                shizukuController.executeCommand(req, deviceIdFlow.value)
            },
            onChunk = { chunk -> shizukuController.streamAssembler.onChunk(chunk) },
            onChunkEnd = { end -> shizukuController.streamAssembler.onChunkEnd(end) },
        )
        logcatManager = LogcatSessionManager(
            sendEvent = { evt -> wiring.sendMessage(evt) },
        )
        shizukuController.attachLogcatManager(logcatManager)
        shizukuController.attachFrameSender { msg -> wiring.sendMessage(msg) }
        shizukuController.attachClipboardEventHandler { text, deviceTs ->
            lifecycleScope.launch {
                wiring.sendMessage(
                    pc.shared.protocol.EventClipboardChanged(
                        msgId = java.util.UUID.randomUUID().toString(),
                        deviceId = deviceIdFlow.value,
                        ts = System.currentTimeMillis(),
                        text = text,
                        deviceTs = deviceTs,
                    ),
                )
            }
        }

        mediaKeyBridge = MediaKeySessionBridge(
            context = this,
            deviceIdProvider = { deviceIdFlow.value },
            onKeyPressed = { evt ->
                lifecycleScope.launch { wiring.sendMessage(evt) }
            },
        )
        mediaKeyBridge.start()

        VolumeComboAccessibilityService.onVolumeComboListener = { deviceTs ->
            lifecycleScope.launch {
                wiring.sendMessage(
                    pc.shared.protocol.EventKeyPressed(
                        msgId = java.util.UUID.randomUUID().toString(),
                        deviceId = deviceIdFlow.value,
                        ts = System.currentTimeMillis(),
                        keyCode = "VOLUME_COMBO",
                        comboId = "VOLUME_UP_DOWN",
                        deviceTs = deviceTs,
                    ),
                )
            }
        }

        // 裝置離線時自動退訂全部 logcat 進程
        lifecycleScope.launch {
            wiring.state.collect { state ->
                if (state !is ConnectionState.Connected) {
                    logcatManager.unsubscribeAll()
                }
            }
        }

        telemetrySender = TelemetrySender(
            connectionState = wiring.state,
            deviceIdProvider = { deviceIdFlow.value },
            collectTelemetry = { shizukuController.collectTelemetry() },
            sendFrame = { frame -> wiring.sendMessage(frame) },
        )
        telemetrySender.start(lifecycleScope)
        shizukuController.registerListeners()

        lifecycleScope.launch {
            deviceIdFlow.value = identity.getOrCreateDeviceId()
        }

        setContent {
            val deviceId by deviceIdFlow.collectAsState()
            val shizukuStatus by shizukuController.status.collectAsState()
            val connectionState by wiring.state.collectAsState()
            val savedConfig by settingsStore.configFlow.collectAsState(initial = AgentConnectionConfig())

            PhantomAgentApp(
                deviceId = deviceId,
                shizukuStatus = shizukuStatus,
                connectionState = connectionState,
                savedConfig = savedConfig,
                onInstallShizuku = ::openShizukuDownloadPage,
                onStartOrAuthorizeShizuku = ::handleStartOrAuthorizeShizuku,
                onSaveAndConnect = { config ->
                    lifecycleScope.launch {
                        settingsStore.save(config)
                        val resolvedId = identity.getOrCreateDeviceId()
                        deviceIdFlow.value = resolvedId
                        wiring.start(
                            scope = lifecycleScope,
                            config = config,
                            deviceId = resolvedId,
                            deviceInfo = deviceInfoProvider.collect(),
                            capabilities = Capabilities.V2,
                        )
                    }
                },
                onDisconnect = {
                    logcatManager.unsubscribeAll()
                    wiring.stop()
                },
                onOpenAccessibilitySettings = ::openAccessibilitySettings,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        shizukuController.refreshStatus()
    }

    override fun onDestroy() {
        VolumeComboAccessibilityService.onVolumeComboListener = null
        mediaKeyBridge.stop()
        logcatManager.unsubscribeAll()
        telemetrySender.stop()
        wiring.stop()
        shizukuController.unregisterListeners()
        shizukuController.unbindUserService()
        super.onDestroy()
    }

    private fun openShizukuDownloadPage() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/"))
        runCatching { startActivity(intent) }
    }

    private fun openAccessibilitySettings() {
        val intent = Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
        runCatching { startActivity(intent) }
    }

    private fun handleStartOrAuthorizeShizuku() {
        if (!shizukuController.requestPermissionIfRunning()) {
            val launchIntent = packageManager.getLaunchIntentForPackage(ShizukuController.SHIZUKU_PACKAGE)
            if (launchIntent != null) {
                runCatching { startActivity(launchIntent) }
            }
        }
    }
}
