package pc.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import pc.agent.ui.PhantomAgentApp
import java.net.Inet4Address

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
    private lateinit var discoveryController: MdnsDiscoveryController

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val deviceIdFlow = MutableStateFlow("載入中…")
    private val wifiStatusFlow = MutableStateFlow(WifiNetworkStatus())
    private val qrFeedbackFlow = MutableStateFlow<String?>(null)
    private val cameraPermissionDeniedFlow = MutableStateFlow(false)

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            cameraPermissionDeniedFlow.value = false
            launchQrScanner()
        } else {
            cameraPermissionDeniedFlow.value = true
            qrFeedbackFlow.value = "需要相機權限才能掃描配對 QR，請至系統設定開啟相機權限。"
        }
    }

    private val qrScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val raw = result.contents ?: return@registerForActivityResult
        when (val parsed = PairingQrCodec.parse(raw)) {
            is PairingQrParseResult.Valid -> {
                qrFeedbackFlow.value = null
                cameraPermissionDeniedFlow.value = false
                val config = AgentConnectionConfig(
                    host = parsed.data.ip,
                    port = parsed.data.port,
                    authToken = parsed.data.token,
                    serverName = parsed.data.name,
                )
                saveAndConnect(config)
            }

            is PairingQrParseResult.VersionMismatch -> {
                qrFeedbackFlow.value = "配對碼版本不符（偵測到 v${parsed.foundVersion}，本機支援 v${parsed.expectedVersion}），請更新兩端 App。"
            }

            is PairingQrParseResult.Invalid -> {
                qrFeedbackFlow.value = "這不是幻控的配對 QR"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        identity = DeviceIdentity.fromContext(this)
        settingsStore = AgentSettingsStore.fromContext(this)
        deviceInfoProvider = DeviceInfoProvider(this)
        shizukuController = ShizukuController(this)
        discoveryController = MdnsDiscoveryController(NsdDiscoveryBackend(this))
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
        registerNetworkCallback()

        lifecycleScope.launch {
            deviceIdFlow.value = identity.getOrCreateDeviceId()
        }

        setContent {
            val deviceId by deviceIdFlow.collectAsState()
            val shizukuStatus by shizukuController.status.collectAsState()
            val connectionState by wiring.state.collectAsState()
            val savedConfig by settingsStore.configFlow.collectAsState(initial = AgentConnectionConfig())
            val wifiStatus by wifiStatusFlow.collectAsState()
            val discoveryState by discoveryController.state.collectAsState()
            val qrFeedback by qrFeedbackFlow.collectAsState()
            val cameraPermissionDenied by cameraPermissionDeniedFlow.collectAsState()

            PhantomAgentApp(
                deviceId = deviceId,
                shizukuStatus = shizukuStatus,
                connectionState = connectionState,
                savedConfig = savedConfig,
                wifiStatus = wifiStatus,
                discoveryState = discoveryState,
                qrFeedback = qrFeedback,
                cameraPermissionDenied = cameraPermissionDenied,
                onInstallShizuku = ::openShizukuDownloadPage,
                onStartOrAuthorizeShizuku = ::handleStartOrAuthorizeShizuku,
                onSaveAndConnect = ::saveAndConnect,
                onDisconnect = {
                    logcatManager.unsubscribeAll()
                    wiring.stop()
                },
                onScanQr = ::requestCameraAndScanQr,
                onOpenAppSettings = ::openAppSettings,
                onStartDiscovery = { discoveryController.startSearch(lifecycleScope) },
                onStopDiscovery = { discoveryController.stopSearch() },
                onOpenAccessibilitySettings = ::openAccessibilitySettings,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        shizukuController.refreshStatus()
        refreshWifiStatus(networkLost = false)
    }

    override fun onDestroy() {
        unregisterNetworkCallback()
        discoveryController.stopSearch()
        VolumeComboAccessibilityService.onVolumeComboListener = null
        mediaKeyBridge.stop()
        logcatManager.unsubscribeAll()
        telemetrySender.stop()
        wiring.close()
        shizukuController.unregisterListeners()
        shizukuController.unbindUserService()
        super.onDestroy()
    }

    private fun saveAndConnect(config: AgentConnectionConfig) {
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
    }

    private fun requestCameraAndScanQr() {
        qrFeedbackFlow.value = null
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            cameraPermissionDeniedFlow.value = false
            launchQrScanner()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchQrScanner() {
        runCatching {
            val options = ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("請將相機對準電腦端顯示的幻控配對 QR")
                .setBeepEnabled(false)
                .setOrientationLocked(false)
            qrScanLauncher.launch(options)
        }.onFailure {
            qrFeedbackFlow.value = "無法開啟掃碼相機，請確認裝置相機可用後再試。"
        }
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityManager = cm
        refreshWifiStatus(networkLost = false)

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                refreshWifiStatus(networkLost = false)
                wiring.notifyNetworkRestored()
            }

            override fun onLost(network: Network) {
                refreshWifiStatus(networkLost = true)
            }
        }
        networkCallback = callback
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { cm.registerNetworkCallback(request, callback) }
    }

    private fun unregisterNetworkCallback() {
        val cm = connectivityManager
        val cb = networkCallback
        networkCallback = null
        if (cm != null && cb != null) {
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
    }

    private fun refreshWifiStatus(networkLost: Boolean) {
        val cm = connectivityManager
        val activeNetwork = cm?.activeNetwork
        val capabilities = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val isWifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val localIp = activeNetwork?.let { net ->
            cm.getLinkProperties(net)
                ?.linkAddresses
                ?.mapNotNull { it.address as? Inet4Address }
                ?.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?.hostAddress
        }
        wifiStatusFlow.value = WifiNetworkStatus(
            isWifiConnected = isWifi,
            localIpv4 = localIp,
            isNetworkLost = networkLost && !isWifi,
        )
    }

    private fun openShizukuDownloadPage() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/"))
        runCatching { startActivity(intent) }
    }

    private fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        runCatching { startActivity(intent) }
    }

    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        )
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
