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
import androidx.activity.enableEdgeToEdge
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
 * QR 掃碼狀態碼（由 UI 層映射 i18n 字串資源，避免非 UI 層硬編碼自然語言）。
 */
sealed interface QrFeedbackState {
    data object None : QrFeedbackState
    data object InvalidQr : QrFeedbackState
    data class VersionMismatch(val foundVersion: Int, val expectedVersion: Int) : QrFeedbackState
    data object CameraPermissionDenied : QrFeedbackState
    data object ScannerUnavailable : QrFeedbackState
}

/**
 * 幻控 Android Agent 主進入點。
 */
class MainActivity : ComponentActivity() {

    private lateinit var identity: DeviceIdentity
    private lateinit var settingsStore: AgentSettingsStore
    private lateinit var preferencesStore: AgentPreferencesStore
    private lateinit var deviceInfoProvider: DeviceInfoProvider
    private lateinit var shizukuController: ShizukuController
    private lateinit var wiring: PcWiring
    private lateinit var telemetrySender: TelemetrySender
    private lateinit var logcatManager: LogcatSessionManager
    private lateinit var mediaKeyBridge: MediaKeySessionBridge
    private lateinit var discoveryController: MdnsDiscoveryController

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val deviceIdFlow = MutableStateFlow("")
    private val wifiStatusFlow = MutableStateFlow(WifiNetworkStatus())
    private val qrFeedbackFlow = MutableStateFlow<QrFeedbackState>(QrFeedbackState.None)
    private val currentPrefsFlow = MutableStateFlow(AgentPreferences())
    private val notificationThrottler = ConnectionNotificationThrottler()

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            qrFeedbackFlow.value = QrFeedbackState.None
            launchQrScanner()
        } else {
            qrFeedbackFlow.value = QrFeedbackState.CameraPermissionDenied
        }
    }

    private val qrScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val raw = result.contents ?: return@registerForActivityResult
        when (val parsed = PairingQrCodec.parse(raw)) {
            is PairingQrParseResult.Valid -> {
                qrFeedbackFlow.value = QrFeedbackState.None
                val config = AgentConnectionConfig(
                    host = parsed.data.ip,
                    port = parsed.data.port,
                    authToken = parsed.data.token,
                    serverName = parsed.data.name,
                )
                saveAndConnect(config)
            }

            is PairingQrParseResult.VersionMismatch -> {
                qrFeedbackFlow.value = QrFeedbackState.VersionMismatch(
                    foundVersion = parsed.foundVersion,
                    expectedVersion = parsed.expectedVersion,
                )
            }

            is PairingQrParseResult.Invalid -> {
                qrFeedbackFlow.value = QrFeedbackState.InvalidQr
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AgentLocaleManager.wrapBaseContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        identity = DeviceIdentity.fromContext(this)
        settingsStore = AgentSettingsStore.fromContext(this)
        preferencesStore = AgentPreferencesStore.fromContext(this)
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
            if (!currentPrefsFlow.value.clipboardReportEnabled) return@attachClipboardEventHandler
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
                if (!currentPrefsFlow.value.bluetoothMediaKeyEnabled) return@MediaKeySessionBridge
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

        lifecycleScope.launch {
            preferencesStore.preferencesFlow.collect { prefs ->
                currentPrefsFlow.value = prefs
                syncForegroundService(prefs.keepAliveForegroundService, wiring.state.value)
            }
        }

        lifecycleScope.launch {
            wiring.state.collect { state ->
                if (state !is ConnectionState.Connected) {
                    logcatManager.unsubscribeAll()
                }
                syncForegroundService(currentPrefsFlow.value.keepAliveForegroundService, state)
                if (currentPrefsFlow.value.connectionNotificationEnabled && notificationThrottler.onStateChanged(state)) {
                    postThrottledDisconnectNotification()
                }
            }
        }

        telemetrySender = TelemetrySender(
            connectionState = wiring.state,
            deviceIdProvider = { deviceIdFlow.value },
            collectTelemetry = { shizukuController.collectTelemetry() },
            sendFrame = { frame -> wiring.sendMessage(frame) },
            intervalOverrideMsProvider = {
                val prefs = currentPrefsFlow.value
                val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                val screenOff = pm?.isInteractive == false
                PowerSavePolicy.effectiveIntervalMs(
                    baseIntervalMs = prefs.telemetryIntervalSec * 1_000L,
                    screenOff = screenOff,
                    foregroundServiceEnabled = prefs.keepAliveForegroundService,
                    powerSaveEnabled = prefs.screenOffPowerSave,
                )
            },
        )
        telemetrySender.start(lifecycleScope)
        shizukuController.registerListeners()
        registerNetworkCallback()

        lifecycleScope.launch {
            deviceIdFlow.value = identity.getOrCreateDeviceId()
            val synced = AgentLocaleManager.syncFromSystemIfSupported(this@MainActivity)
            settingsStore.saveLanguageMode(synced)
        }

        setContent {
            val deviceId by deviceIdFlow.collectAsState()
            val shizukuStatus by shizukuController.status.collectAsState()
            val connectionState by wiring.state.collectAsState()
            val savedConfig by settingsStore.configFlow.collectAsState(initial = AgentConnectionConfig())
            val preferences by preferencesStore.preferencesFlow.collectAsState(initial = AgentPreferences())
            val wifiStatus by wifiStatusFlow.collectAsState()
            val discoveryState by discoveryController.state.collectAsState()
            val qrFeedback by qrFeedbackFlow.collectAsState()

            PhantomAgentApp(
                deviceId = deviceId,
                shizukuStatus = shizukuStatus,
                connectionState = connectionState,
                savedConfig = savedConfig,
                preferences = preferences,
                wifiStatus = wifiStatus,
                discoveryState = discoveryState,
                qrFeedback = qrFeedback,
                onUpdatePreferences = { updated ->
                    lifecycleScope.launch { preferencesStore.save(updated) }
                },
                onSelectLanguage = { mode ->
                    lifecycleScope.launch {
                        settingsStore.saveLanguageMode(mode)
                        preferencesStore.save(preferences.copy(languageMode = mode))
                    }
                    AgentLocaleManager.applyLanguage(this@MainActivity, mode)
                },
                onClearToken = {
                    lifecycleScope.launch {
                        settingsStore.save(savedConfig.copy(authToken = ""))
                        wiring.stop()
                    }
                },
                onResetDefaults = {
                    lifecycleScope.launch { preferencesStore.resetDefaults() }
                },
                onOpenBatterySettings = ::openBatterySettings,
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

    override fun onStop() {
        discoveryController.stopSearch()
        super.onStop()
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
        qrFeedbackFlow.value = QrFeedbackState.None
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchQrScanner()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchQrScanner() {
        runCatching {
            val options = ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(getString(R.string.qr_prompt))
                .setBeepEnabled(false)
                .setOrientationLocked(false)
            qrScanLauncher.launch(options)
        }.onFailure {
            qrFeedbackFlow.value = QrFeedbackState.ScannerUnavailable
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

    private fun syncForegroundService(enabled: Boolean, state: ConnectionState) {
        if (!enabled) {
            AgentForegroundService.stop(this)
            return
        }
        val text = when (state) {
            is ConnectionState.Connected -> getString(R.string.term_connected)
            is ConnectionState.Reconnecting -> getString(R.string.conn_status_reconnecting, state.attempt, state.nextDelayMs / 1000)
            is ConnectionState.Connecting -> getString(R.string.conn_status_connecting)
            else -> getString(R.string.fgs_notif_running)
        }
        AgentForegroundService.startOrUpdate(this, text)
    }

    private fun openBatterySettings() {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        runCatching { startActivity(intent) }.onFailure { openAppSettings() }
    }

    private fun postThrottledDisconnectNotification() {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return
            val channel = android.app.NotificationChannel(
                ConnectionNotificationThrottler.CHANNEL_ID,
                getString(R.string.notif_conn_channel_name),
                android.app.NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_conn_channel_desc)
            }
            nm.createNotificationChannel(channel)
            val launchIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = android.app.PendingIntent.getActivity(
                this,
                1,
                launchIntent,
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = android.app.Notification.Builder(this, ConnectionNotificationThrottler.CHANNEL_ID)
                .setContentTitle(getString(R.string.notif_conn_dropped_title))
                .setContentText(getString(R.string.notif_conn_dropped_body))
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            nm.notify(ConnectionNotificationThrottler.NOTIFICATION_ID, notification)
        }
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
