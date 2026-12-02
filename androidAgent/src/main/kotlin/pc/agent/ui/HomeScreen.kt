package pc.agent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import pc.agent.AgentConnectionConfig
import pc.agent.ConnectionDiagnostics
import pc.agent.ConnectionState
import pc.agent.DiscoveryState
import pc.agent.MdnsDiscoveryController
import pc.agent.ShizukuStatus
import pc.agent.WifiNetworkStatus

/**
 * 幻控 Android Agent 深色主畫面：
 * - 三段 Shizuku 狀態引導（未安裝／未啟動／已授權就緒）
 * - Server 即時連線狀態與連線診斷（Wi-Fi、同網段檢查、錯誤分流與修復引導）
 * - 連線設定區（掃描 QR 快速配對、自動搜尋電腦、手動輸入 Host/Port/Token）
 */
@Composable
fun PhantomAgentApp(
    deviceId: String,
    shizukuStatus: ShizukuStatus,
    connectionState: ConnectionState,
    savedConfig: AgentConnectionConfig,
    wifiStatus: WifiNetworkStatus = WifiNetworkStatus(),
    discoveryState: DiscoveryState = DiscoveryState.Idle,
    qrFeedback: String? = null,
    cameraPermissionDenied: Boolean = false,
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
    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            HomeScreen(
                deviceId = deviceId,
                shizukuStatus = shizukuStatus,
                connectionState = connectionState,
                savedConfig = savedConfig,
                wifiStatus = wifiStatus,
                discoveryState = discoveryState,
                qrFeedback = qrFeedback,
                cameraPermissionDenied = cameraPermissionDenied,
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
    qrFeedback: String? = null,
    cameraPermissionDenied: Boolean = false,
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "幻控 PhantomControl Agent",
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = "裝置 ID：$deviceId",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        ShizukuStatusCard(
            status = shizukuStatus,
            onInstallShizuku = onInstallShizuku,
            onStartOrAuthorizeShizuku = onStartOrAuthorizeShizuku,
        )

        ConnectionStatusCard(
            state = connectionState,
            serverName = savedConfig.serverName,
            targetHost = savedConfig.host,
            wifiStatus = wifiStatus,
            onDisconnect = onDisconnect,
        )

        SettingsSection(
            initialConfig = savedConfig,
            discoveryState = discoveryState,
            qrFeedback = qrFeedback,
            cameraPermissionDenied = cameraPermissionDenied,
            onScanQr = onScanQr,
            onOpenAppSettings = onOpenAppSettings,
            onStartDiscovery = onStartDiscovery,
            onStopDiscovery = onStopDiscovery,
            onSaveAndConnect = onSaveAndConnect,
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("跨端 KeyMapper（藍牙鍵／音量鍵）", style = MaterialTheme.typography.titleMedium)
                Text(
                    "藍牙耳機媒體鍵預設免無障礙即可運作（若其他媒體 App 正在播放，系統會優先交給該 App）。" +
                        "如需「音量上＋音量下」組合鍵，可選擇性開啟極輕量無障礙服務（僅攔截按鍵，不讀取畫面）。",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = onOpenAccessibilitySettings) {
                    Text("開啟無障礙設定（可選）")
                }
            }
        }
    }
}

@Composable
private fun ShizukuStatusCard(
    status: ShizukuStatus,
    onInstallShizuku: () -> Unit,
    onStartOrAuthorizeShizuku: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = "Shizuku 高權限服務", style = MaterialTheme.typography.titleMedium)
            when (status) {
                ShizukuStatus.NOT_INSTALLED -> {
                    Text(text = "狀態：尚未安裝 Shizuku。請先安裝 Shizuku 以啟用系統級控制。")
                    Button(onClick = onInstallShizuku) {
                        Text(text = "前往安裝 Shizuku")
                    }
                }

                ShizukuStatus.NOT_RUNNING -> {
                    Text(text = "狀態：Shizuku 尚未啟動或尚未授權。請啟動服務並授予權限。")
                    Button(onClick = onStartOrAuthorizeShizuku) {
                        Text(text = "啟動／授權 Shizuku")
                    }
                }

                ShizukuStatus.READY -> {
                    Text(
                        text = "狀態：已授權並就緒（UID 2000 UserService 可用）",
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionStatusCard(
    state: ConnectionState,
    serverName: String,
    targetHost: String,
    wifiStatus: WifiNetworkStatus,
    onDisconnect: () -> Unit,
) {
    val connectedTitle = if (serverName.isNotBlank()) "已連線至 $serverName" else "已連線"
    val label = when (state) {
        is ConnectionState.Disconnected -> "未連線"
        is ConnectionState.Connecting -> "正在連線至桌面伺服器…"
        is ConnectionState.Authenticating -> "正在進行 Token 驗證…"
        is ConnectionState.Connected -> "$connectedTitle（Server ${state.serverVersion ?: "未知"}，心跳 ${state.heartbeatMs}ms）"
        is ConnectionState.AuthFailed -> "驗證失敗：${state.diagnosis?.summary ?: state.reason}"
        is ConnectionState.Reconnecting -> "重連中（第 ${state.attempt} 次，${state.nextDelayMs / 1000}s 後重試）"
    }

    val diagnosis = when (state) {
        is ConnectionState.AuthFailed -> state.diagnosis
        is ConnectionState.Reconnecting -> state.diagnosis
        else -> null
    }
    val sameSubnet = ConnectionDiagnostics.isSameLanSubnet(wifiStatus.localIpv4, targetHost)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = "桌面伺服器連線", style = MaterialTheme.typography.titleMedium)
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
                    text = "Wi-Fi 斷線，等網路回來會自動重連",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                val wifiText = if (wifiStatus.isWifiConnected) {
                    "Wi-Fi 已連線（手機 IP：${wifiStatus.localIpv4 ?: "取得中"}）"
                } else {
                    "目前未連上 Wi-Fi（請確認手機與電腦在同一個區域網路）"
                }
                Text(
                    text = wifiText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (sameSubnet == false && state !is ConnectionState.Connected) {
                Text(
                    text = "提醒：手機 IP（${wifiStatus.localIpv4}）與目標電腦（$targetHost）似乎不在同一個 Wi-Fi 網段。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (diagnosis != null) {
                HorizontalDivider()
                Text(
                    text = "原因：${diagnosis.summary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(
                    text = "怎麼修：${diagnosis.howToFix}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (state !is ConnectionState.Disconnected) {
                OutlinedButton(onClick = onDisconnect) {
                    Text(text = "中斷連線")
                }
            }
        }
    }
}

@Composable
fun SettingsSection(
    initialConfig: AgentConnectionConfig,
    discoveryState: DiscoveryState = DiscoveryState.Idle,
    qrFeedback: String? = null,
    cameraPermissionDenied: Boolean = false,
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

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = "連線設定", style = MaterialTheme.typography.titleMedium)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onScanQr,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("掃描 QR 快速配對")
                }
                val isSearching = discoveryState is DiscoveryState.Searching
                OutlinedButton(
                    onClick = if (isSearching) onStopDiscovery else onStartDiscovery,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (isSearching) "停止搜尋" else "自動搜尋電腦")
                }
            }

            if (!qrFeedback.isNullOrBlank()) {
                Text(
                    text = qrFeedback,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                if (cameraPermissionDenied) {
                    OutlinedButton(onClick = onOpenAppSettings) {
                        Text("前往系統設定開啟相機權限")
                    }
                }
            }

            when (discoveryState) {
                is DiscoveryState.Idle -> Unit

                is DiscoveryState.Searching -> {
                    Text(
                        text = if (discoveryState.servers.isEmpty()) {
                            "正在搜尋同一 Wi-Fi 下的電腦…"
                        } else {
                            "已找到以下電腦（點選自動填入 IP 與埠號）："
                        },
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
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("${srv.displayName}（${srv.host}:${srv.port}）")
                        }
                    }
                }

                is DiscoveryState.Completed -> {
                    Text(
                        text = "搜尋完成（點選自動填入，Token 請掃 QR 或手動貼上）：",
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
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("${srv.displayName}（${srv.host}:${srv.port}）")
                        }
                    }
                }

                is DiscoveryState.TimedOut -> {
                    Text(
                        text = MdnsDiscoveryController.TIMEOUT_MESSAGE,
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
                        text = "目標電腦：$serverName",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    TextButton(onClick = { serverName = "" }) {
                        Text("清除名稱")
                    }
                }
            }

            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                label = { Text("Server Host（LAN / Tailscale IP）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = portText,
                onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
                label = { Text("埠位（預設 48071）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("驗證 Token（請貼上桌面端顯示的 Token）") },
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
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "儲存並連線")
                }
            }
        }
    }
}
