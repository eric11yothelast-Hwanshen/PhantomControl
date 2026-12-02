package pc.agent.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import pc.agent.AgentConnectionConfig
import pc.agent.AppLanguageMode
import pc.agent.ConnectionDiagnostics
import pc.agent.ConnectionErrorKind
import pc.agent.ConnectionState
import pc.agent.DiscoveryState
import pc.agent.QrFeedbackState
import pc.agent.R
import pc.agent.ShizukuStatus
import pc.agent.WifiNetworkStatus

/**
 * 將連線錯誤代碼映射至 Android 字串資源 ID（供 UI 層渲染與單元測試驗證完整性）。
 */
object DiagnosisStringMapper {
    @StringRes
    fun summaryRes(kind: ConnectionErrorKind): Int = when (kind) {
        ConnectionErrorKind.INVALID_TOKEN -> R.string.diag_invalid_token_summary
        ConnectionErrorKind.SERVER_NOT_RUNNING -> R.string.diag_server_not_running_summary
        ConnectionErrorKind.FIREWALL_BLOCKED -> R.string.diag_firewall_blocked_summary
        ConnectionErrorKind.NETWORK_OFFLINE -> R.string.diag_network_offline_summary
        ConnectionErrorKind.WRONG_IP -> R.string.diag_wrong_ip_summary
        ConnectionErrorKind.UNKNOWN -> R.string.diag_unknown_summary
    }

    @StringRes
    fun fixRes(kind: ConnectionErrorKind): Int = when (kind) {
        ConnectionErrorKind.INVALID_TOKEN -> R.string.diag_invalid_token_fix
        ConnectionErrorKind.SERVER_NOT_RUNNING -> R.string.diag_server_not_running_fix
        ConnectionErrorKind.FIREWALL_BLOCKED -> R.string.diag_firewall_blocked_fix
        ConnectionErrorKind.NETWORK_OFFLINE -> R.string.diag_network_offline_fix
        ConnectionErrorKind.WRONG_IP -> R.string.diag_wrong_ip_fix
        ConnectionErrorKind.UNKNOWN -> R.string.diag_unknown_fix
    }
}

private enum class AgentTab(
    @StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    DASHBOARD(R.string.nav_dashboard, Icons.Rounded.Dashboard),
    SETTINGS(R.string.nav_settings, Icons.Rounded.Settings),
    ABOUT(R.string.nav_about, Icons.Rounded.Info),
}

/**
 * 幻控 Android Agent 主框架：
 * - 支援 edge-to-edge（`WindowInsets.safeDrawing` 避開瀏海與狀態列，直立/橫向皆安全）
 * - 三頁籤底部導覽：儀表板 / 設定 / 關於
 * - 統一視覺與動畫規範（[PhantomDesignTokens]）
 */
@Composable
fun PhantomAgentApp(
    deviceId: String,
    shizukuStatus: ShizukuStatus,
    connectionState: ConnectionState,
    savedConfig: AgentConnectionConfig,
    preferences: pc.agent.AgentPreferences = pc.agent.AgentPreferences(),
    wifiStatus: WifiNetworkStatus = WifiNetworkStatus(),
    discoveryState: DiscoveryState = DiscoveryState.Idle,
    qrFeedback: QrFeedbackState = QrFeedbackState.None,
    onUpdatePreferences: (pc.agent.AgentPreferences) -> Unit = {},
    onSelectLanguage: (AppLanguageMode) -> Unit = {},
    onClearToken: () -> Unit = {},
    onResetDefaults: () -> Unit = {},
    onOpenBatterySettings: () -> Unit = {},
    onInstallShizuku: () -> Unit,
    onStartOrAuthorizeShizuku: () -> Unit,
    onSaveAndConnect: (AgentConnectionConfig) -> Unit,
    onDisconnect: () -> Unit,
    onScanQr: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onStartDiscovery: () -> Unit = {},
    onStopDiscovery: () -> Unit = {},
    onOpenAccessibilitySettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val systemReduceMotion = remember(context) { PhantomDesignTokens.isSystemReduceMotion(context) }
    val reduceMotion = systemReduceMotion || preferences.reduceMotion
    var selectedTab by rememberSaveable { mutableStateOf(AgentTab.DASHBOARD) }
    var replayOnboarding by rememberSaveable { mutableStateOf(false) }
    val showOnboarding = !preferences.onboardingCompleted || replayOnboarding
    val baseDensity = androidx.compose.ui.platform.LocalDensity.current
    val scaledDensity = remember(baseDensity, preferences.fontScale) {
        androidx.compose.ui.unit.Density(
            density = baseDensity.density,
            fontScale = baseDensity.fontScale * preferences.fontScale,
        )
    }

    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides scaledDensity,
    ) {
        PhantomAgentTheme(
            themeMode = preferences.themeMode,
            dynamicColor = preferences.dynamicColor,
            cardCornerDp = preferences.cardCornerDp,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets.safeDrawing,
                    bottomBar = {
                        NavigationBar {
                            AgentTab.entries.forEach { tab ->
                                val label = stringResource(tab.labelRes)
                                NavigationBarItem(
                                    selected = selectedTab == tab,
                                    onClick = { selectedTab = tab },
                                    icon = { Icon(tab.icon, contentDescription = label) },
                                    label = { Text(label) },
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        AnimatedContent(
                            targetState = selectedTab,
                            transitionSpec = {
                                if (reduceMotion) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    fadeIn(PhantomDesignTokens.pageSpring()) togetherWith fadeOut(PhantomDesignTokens.pageSpring())
                                }
                            },
                            label = "agent_tab_transition",
                        ) { tab ->
                            when (tab) {
                                AgentTab.DASHBOARD -> HomeScreen(
                                    deviceId = deviceId,
                                    shizukuStatus = shizukuStatus,
                                    connectionState = connectionState,
                                    savedConfig = savedConfig,
                                    wifiStatus = wifiStatus,
                                    discoveryState = discoveryState,
                                    qrFeedback = qrFeedback,
                                    reduceMotion = reduceMotion,
                                    onInstallShizuku = onInstallShizuku,
                                    onStartOrAuthorizeShizuku = onStartOrAuthorizeShizuku,
                                    onSaveAndConnect = onSaveAndConnect,
                                    onDisconnect = onDisconnect,
                                    onScanQr = onScanQr,
                                    onOpenAppSettings = onOpenAppSettings,
                                    onStartDiscovery = onStartDiscovery,
                                    onStopDiscovery = onStopDiscovery,
                                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                                )

                                AgentTab.SETTINGS -> AgentSettingsScreen(
                                    preferences = preferences,
                                    savedConfig = savedConfig,
                                    deviceId = deviceId,
                                    shizukuStatus = shizukuStatus,
                                    connectionState = connectionState,
                                    reduceMotion = reduceMotion,
                                    onUpdatePreferences = onUpdatePreferences,
                                    onSelectLanguage = onSelectLanguage,
                                    onClearToken = onClearToken,
                                    onResetDefaults = onResetDefaults,
                                    onOpenBatterySettings = onOpenBatterySettings,
                                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                                    onReplayOnboarding = { replayOnboarding = true },
                                )

                                AgentTab.ABOUT -> AgentAboutScreen(
                                    updateChannel = preferences.updateChannel,
                                )
                            }
                        }
                    }
                }

                if (showOnboarding) {
                    OnboardingOverlay(
                        onComplete = {
                            replayOnboarding = false
                            if (!preferences.onboardingCompleted) {
                                onUpdatePreferences(preferences.copy(onboardingCompleted = true))
                            }
                        },
                        onInstallShizuku = onInstallShizuku,
                        onStartOrAuthorizeShizuku = onStartOrAuthorizeShizuku,
                        onOpenAppSettings = onOpenAppSettings,
                        onScanQr = onScanQr,
                    )
                }
            }
        }
    }
}

@Composable
fun HomeScreen(
    deviceId: String,
    shizukuStatus: ShizukuStatus,
    connectionState: ConnectionState,
    savedConfig: AgentConnectionConfig,
    wifiStatus: WifiNetworkStatus = WifiNetworkStatus(),
    discoveryState: DiscoveryState = DiscoveryState.Idle,
    qrFeedback: QrFeedbackState = QrFeedbackState.None,
    reduceMotion: Boolean = false,
    onInstallShizuku: () -> Unit,
    onStartOrAuthorizeShizuku: () -> Unit,
    onSaveAndConnect: (AgentConnectionConfig) -> Unit,
    onDisconnect: () -> Unit,
    onScanQr: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onStartDiscovery: () -> Unit = {},
    onStopDiscovery: () -> Unit = {},
    onOpenAccessibilitySettings: () -> Unit = {},
) {
    val resolvedDeviceId = deviceId.ifBlank { stringResource(R.string.home_loading) }
    val bannerState = remember(connectionState, wifiStatus, savedConfig.host) {
        ConnectionHealthBannerResolver.resolve(
            connectionState = connectionState,
            wifiStatus = wifiStatus,
            hasSavedHost = savedConfig.host.isNotBlank(),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(PhantomDesignTokens.SECTION_SPACING_DP.dp),
    ) {
        Text(
            text = stringResource(R.string.nav_dashboard),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = stringResource(R.string.home_device_id, resolvedDeviceId),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        ConnectionHealthBanner(
            state = bannerState,
            onReconnect = {
                if (savedConfig.host.isNotBlank()) {
                    onSaveAndConnect(savedConfig)
                }
            },
        )

        ShizukuStatusCard(
            status = shizukuStatus,
            reduceMotion = reduceMotion,
            onInstallShizuku = onInstallShizuku,
            onStartOrAuthorizeShizuku = onStartOrAuthorizeShizuku,
        )

        ConnectionStatusCard(
            state = connectionState,
            serverName = savedConfig.serverName,
            targetHost = savedConfig.host,
            targetPort = savedConfig.port,
            wifiStatus = wifiStatus,
            reduceMotion = reduceMotion,
            onDisconnect = onDisconnect,
        )

        SettingsSection(
            initialConfig = savedConfig,
            discoveryState = discoveryState,
            qrFeedback = qrFeedback,
            reduceMotion = reduceMotion,
            onScanQr = onScanQr,
            onOpenAppSettings = onOpenAppSettings,
            onStartDiscovery = onStartDiscovery,
            onStopDiscovery = onStopDiscovery,
            onSaveAndConnect = onSaveAndConnect,
        )

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .phantomPressScale(!reduceMotion),
            shape = PhantomDesignTokens.CardShape,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.keymapper_card_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(R.string.keymapper_card_desc),
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(
                    onClick = onOpenAccessibilitySettings,
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(stringResource(R.string.btn_open_accessibility))
                }
            }
        }
    }
}

@Composable
private fun ShizukuStatusCard(
    status: ShizukuStatus,
    reduceMotion: Boolean,
    onInstallShizuku: () -> Unit,
    onStartOrAuthorizeShizuku: () -> Unit,
) {
    var guideExpanded by rememberSaveable { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .phantomPressScale(!reduceMotion),
        shape = PhantomDesignTokens.CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .then(
                    if (reduceMotion) Modifier else Modifier.animateContentSize(PhantomDesignTokens.pageSpring()),
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.shizuku_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(onClick = { guideExpanded = !guideExpanded }) {
                    Text(
                        stringResource(
                            if (guideExpanded) R.string.btn_hide_guide else R.string.btn_view_guide,
                        ),
                    )
                }
            }

            when (status) {
                ShizukuStatus.NOT_INSTALLED -> {
                    Text(text = stringResource(R.string.shizuku_not_installed))
                    Button(
                        onClick = onInstallShizuku,
                        shape = PhantomDesignTokens.ButtonShape,
                    ) {
                        Text(text = stringResource(R.string.shizuku_install_btn))
                    }
                }

                ShizukuStatus.NOT_RUNNING -> {
                    Text(text = stringResource(R.string.shizuku_not_running))
                    Button(
                        onClick = onStartOrAuthorizeShizuku,
                        shape = PhantomDesignTokens.ButtonShape,
                    ) {
                        Text(text = stringResource(R.string.shizuku_authorize_btn))
                    }
                }

                ShizukuStatus.READY -> {
                    Text(
                        text = stringResource(R.string.shizuku_ready),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            AnimatedVisibility(
                visible = guideExpanded,
                enter = if (reduceMotion) EnterTransition.None else fadeIn() + slideInVertically(),
                exit = if (reduceMotion) ExitTransition.None else fadeOut(),
            ) {
                Text(
                    text = stringResource(R.string.shizuku_guide_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ConnectionStatusCard(
    state: ConnectionState,
    serverName: String,
    targetHost: String,
    targetPort: Int,
    wifiStatus: WifiNetworkStatus,
    reduceMotion: Boolean,
    onDisconnect: () -> Unit,
) {
    val unknownVer = stringResource(R.string.conn_status_unknown_ver)
    val diagnosis = when (state) {
        is ConnectionState.AuthFailed -> state.diagnosis
        is ConnectionState.Reconnecting -> state.diagnosis
        else -> null
    }
    val diagSummary = diagnosis?.let { stringResource(DiagnosisStringMapper.summaryRes(it.kind)) }
    val diagFix = diagnosis?.let { stringResource(DiagnosisStringMapper.fixRes(it.kind), targetPort) }

    val label = when (state) {
        is ConnectionState.Disconnected -> stringResource(R.string.conn_status_disconnected)
        is ConnectionState.Connecting -> stringResource(R.string.conn_status_connecting)
        is ConnectionState.Authenticating -> stringResource(R.string.conn_status_authenticating)
        is ConnectionState.Connected -> {
            val ver = state.serverVersion ?: unknownVer
            if (serverName.isNotBlank()) {
                stringResource(R.string.conn_status_connected_named, serverName, ver, state.heartbeatMs)
            } else {
                stringResource(R.string.conn_status_connected, ver, state.heartbeatMs)
            }
        }

        is ConnectionState.AuthFailed -> stringResource(
            R.string.conn_status_auth_failed,
            diagSummary ?: state.reason,
        )

        is ConnectionState.Reconnecting -> stringResource(
            R.string.conn_status_reconnecting,
            state.attempt,
            state.nextDelayMs / 1000,
        )
    }

    val sameSubnet = ConnectionDiagnostics.isSameLanSubnet(wifiStatus.localIpv4, targetHost)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .phantomPressScale(!reduceMotion),
        shape = PhantomDesignTokens.CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.conn_card_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = label,
                color = when (state) {
                    is ConnectionState.AuthFailed -> MaterialTheme.colorScheme.error
                    is ConnectionState.Connected -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )

            if (wifiStatus.isNetworkLost) {
                Text(
                    text = stringResource(R.string.conn_wifi_lost),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                val wifiText = if (wifiStatus.isWifiConnected) {
                    val ipText = wifiStatus.localIpv4 ?: stringResource(R.string.conn_wifi_ip_pending)
                    stringResource(R.string.conn_wifi_connected, ipText)
                } else {
                    stringResource(R.string.conn_wifi_disconnected)
                }
                Text(
                    text = wifiText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (sameSubnet == false && state !is ConnectionState.Connected) {
                Text(
                    text = stringResource(
                        R.string.conn_subnet_mismatch,
                        wifiStatus.localIpv4.orEmpty(),
                        targetHost,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (diagSummary != null && diagFix != null) {
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.conn_diag_reason, diagSummary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(
                    text = stringResource(R.string.conn_diag_fix, diagFix),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (state !is ConnectionState.Disconnected) {
                OutlinedButton(
                    onClick = onDisconnect,
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(text = stringResource(R.string.term_disconnect))
                }
            }
        }
    }
}

@Composable
fun SettingsSection(
    initialConfig: AgentConnectionConfig,
    discoveryState: DiscoveryState = DiscoveryState.Idle,
    qrFeedback: QrFeedbackState = QrFeedbackState.None,
    reduceMotion: Boolean = false,
    onScanQr: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onStartDiscovery: () -> Unit = {},
    onStopDiscovery: () -> Unit = {},
    onSaveAndConnect: (AgentConnectionConfig) -> Unit,
) {
    var host by remember(initialConfig.host) { mutableStateOf(initialConfig.host) }
    var portText by remember(initialConfig.port) { mutableStateOf(initialConfig.port.toString()) }
    var token by remember(initialConfig.authToken) { mutableStateOf(initialConfig.authToken) }
    var serverName by remember(initialConfig.serverName) { mutableStateOf(initialConfig.serverName) }

    val qrFeedbackText = when (qrFeedback) {
        QrFeedbackState.None -> null
        QrFeedbackState.InvalidQr -> stringResource(R.string.qr_err_invalid)
        is QrFeedbackState.VersionMismatch -> stringResource(
            R.string.qr_err_version_mismatch,
            qrFeedback.foundVersion,
            qrFeedback.expectedVersion,
        )

        QrFeedbackState.CameraPermissionDenied -> stringResource(R.string.qr_err_camera_denied)
        QrFeedbackState.ScannerUnavailable -> stringResource(R.string.qr_err_camera_unavailable)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .phantomPressScale(!reduceMotion),
        shape = PhantomDesignTokens.CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(PhantomDesignTokens.SECTION_SPACING_DP.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_conn_title),
                style = MaterialTheme.typography.titleMedium,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onScanQr,
                    shape = PhantomDesignTokens.ButtonShape,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.btn_scan_qr))
                }
                val isSearching = discoveryState is DiscoveryState.Searching
                OutlinedButton(
                    onClick = if (isSearching) onStopDiscovery else onStartDiscovery,
                    shape = PhantomDesignTokens.ButtonShape,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        stringResource(
                            if (isSearching) R.string.btn_stop_discover else R.string.btn_discover_pc,
                        ),
                    )
                }
            }

            if (!qrFeedbackText.isNullOrBlank()) {
                Text(
                    text = qrFeedbackText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                if (qrFeedback is QrFeedbackState.CameraPermissionDenied) {
                    OutlinedButton(
                        onClick = onOpenAppSettings,
                        shape = PhantomDesignTokens.ButtonShape,
                    ) {
                        Text(stringResource(R.string.btn_open_app_settings))
                    }
                }
            }

            when (discoveryState) {
                is DiscoveryState.Idle -> Unit

                is DiscoveryState.Searching -> {
                    Text(
                        text = stringResource(
                            if (discoveryState.servers.isEmpty()) R.string.mdns_searching else R.string.mdns_found_hint,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    discoveryState.servers.forEach { srv ->
                        OutlinedButton(
                            onClick = {
                                host = srv.host
                                portText = srv.port.toString()
                                serverName = srv.displayName
                                onStopDiscovery()
                            },
                            shape = PhantomDesignTokens.ButtonShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("${srv.displayName} (${srv.host}:${srv.port})")
                        }
                    }
                }

                is DiscoveryState.Completed -> {
                    Text(
                        text = stringResource(R.string.mdns_completed_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    discoveryState.servers.forEach { srv ->
                        OutlinedButton(
                            onClick = {
                                host = srv.host
                                portText = srv.port.toString()
                                serverName = srv.displayName
                            },
                            shape = PhantomDesignTokens.ButtonShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("${srv.displayName} (${srv.host}:${srv.port})")
                        }
                    }
                }

                is DiscoveryState.TimedOut -> {
                    Text(
                        text = stringResource(R.string.mdns_timeout),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                is DiscoveryState.Error -> {
                    Text(
                        text = discoveryState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            if (serverName.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.label_target_pc, serverName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    TextButton(onClick = { serverName = "" }) {
                        Text(stringResource(R.string.btn_clear_name))
                    }
                }
            }

            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                label = { Text(stringResource(R.string.field_server_host)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = portText,
                onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
                label = { Text(stringResource(R.string.field_server_port)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text(stringResource(R.string.field_auth_token)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(4.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val parsedPort = portText.toIntOrNull() ?: AgentConnectionConfig.DEFAULT_PORT
                val candidate = AgentConnectionConfig(
                    host = host.trim(),
                    port = parsedPort,
                    authToken = token.trim(),
                    serverName = serverName.trim(),
                )
                Button(
                    onClick = { onSaveAndConnect(candidate) },
                    enabled = candidate.isReady,
                    shape = PhantomDesignTokens.ButtonShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = stringResource(R.string.btn_save_and_connect))
                }
            }
        }
    }
}

@Composable
private fun QuickAppearanceSettingsScreen(
    languageMode: AppLanguageMode,
    themeMode: AgentThemeMode,
    dynamicColor: Boolean,
    reduceMotion: Boolean,
    onSelectLanguage: (AppLanguageMode) -> Unit,
    onSelectTheme: (AgentThemeMode) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onToggleReduceMotion: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(PhantomDesignTokens.SECTION_SPACING_DP.dp),
    ) {
        Text(
            text = stringResource(R.string.nav_settings),
            style = MaterialTheme.typography.headlineSmall,
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = PhantomDesignTokens.CardShape,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.term_language), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = languageMode == AppLanguageMode.SYSTEM,
                        onClick = { onSelectLanguage(AppLanguageMode.SYSTEM) },
                        label = { Text(stringResource(R.string.lang_system)) },
                    )
                    FilterChip(
                        selected = languageMode == AppLanguageMode.ZH_TW,
                        onClick = { onSelectLanguage(AppLanguageMode.ZH_TW) },
                        label = { Text(stringResource(R.string.lang_zh_tw)) },
                    )
                    FilterChip(
                        selected = languageMode == AppLanguageMode.EN,
                        onClick = { onSelectLanguage(AppLanguageMode.EN) },
                        label = { Text(stringResource(R.string.lang_en)) },
                    )
                }

                HorizontalDivider()

                Text(stringResource(R.string.theme_title), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = themeMode == AgentThemeMode.DARK,
                        onClick = { onSelectTheme(AgentThemeMode.DARK) },
                        label = { Text(stringResource(R.string.theme_dark)) },
                    )
                    FilterChip(
                        selected = themeMode == AgentThemeMode.LIGHT,
                        onClick = { onSelectTheme(AgentThemeMode.LIGHT) },
                        label = { Text(stringResource(R.string.theme_light)) },
                    )
                    FilterChip(
                        selected = themeMode == AgentThemeMode.SYSTEM,
                        onClick = { onSelectTheme(AgentThemeMode.SYSTEM) },
                        label = { Text(stringResource(R.string.theme_system)) },
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.dynamic_color_title), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.dynamic_color_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = dynamicColor, onCheckedChange = onToggleDynamicColor)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.reduce_motion_title), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.reduce_motion_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = reduceMotion, onCheckedChange = onToggleReduceMotion)
                }
            }
        }
    }
}

@Composable
private fun AgentAboutPreviewScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(PhantomDesignTokens.SECTION_SPACING_DP.dp),
    ) {
        Text(
            text = stringResource(R.string.nav_about),
            style = MaterialTheme.typography.headlineSmall,
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = PhantomDesignTokens.CardShape,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PhantomBrandIcon(size = 64.dp, contentDescription = stringResource(R.string.app_name))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.about_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.about_license),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
