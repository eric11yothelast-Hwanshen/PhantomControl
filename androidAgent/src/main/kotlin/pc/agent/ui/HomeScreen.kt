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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import pc.agent.ConnectionState
import pc.agent.ShizukuStatus

/**
 * 幻控 Android Agent 深色主畫面：
 * - 三段 Shizuku 狀態引導（未安裝／未啟動／已授權就緒）
 * - Server 即時連線狀態
 * - 連線設定區（Host、Port、Token）
 */
@Composable
fun PhantomAgentApp(
    deviceId: String,
    shizukuStatus: ShizukuStatus,
    connectionState: ConnectionState,
    savedConfig: AgentConnectionConfig,
    onInstallShizuku: () -> Unit,
    onStartOrAuthorizeShizuku: () -> Unit,
    onSaveAndConnect: (AgentConnectionConfig) -> Unit,
    onDisconnect: () -> Unit,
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
                onInstallShizuku = onInstallShizuku,
                onStartOrAuthorizeShizuku = onStartOrAuthorizeShizuku,
                onSaveAndConnect = onSaveAndConnect,
                onDisconnect = onDisconnect,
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
    onInstallShizuku: () -> Unit,
    onStartOrAuthorizeShizuku: () -> Unit,
    onSaveAndConnect: (AgentConnectionConfig) -> Unit,
    onDisconnect: () -> Unit,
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
            onDisconnect = onDisconnect,
        )

        SettingsSection(
            initialConfig = savedConfig,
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
    onDisconnect: () -> Unit,
) {
    val label = when (state) {
        is ConnectionState.Disconnected -> "未連線"
        is ConnectionState.Connecting -> "正在連線至桌面伺服器…"
        is ConnectionState.Authenticating -> "正在進行 Token 驗證…"
        is ConnectionState.Connected -> "已連線（Server ${state.serverVersion ?: "未知"}，心跳 ${state.heartbeatMs}ms）"
        is ConnectionState.AuthFailed -> "驗證失敗：${state.reason}"
        is ConnectionState.Reconnecting -> "重連中（第 ${state.attempt} 次，${state.nextDelayMs / 1000}s 後重試）"
    }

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
                color = if (state is ConnectionState.AuthFailed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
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
    onSaveAndConnect: (AgentConnectionConfig) -> Unit,
) {
    var host by remember(initialConfig.host) { mutableStateOf(initialConfig.host) }
    var portText by remember(initialConfig.port) { mutableStateOf(initialConfig.port.toString()) }
    var token by remember(initialConfig.authToken) { mutableStateOf(initialConfig.authToken) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = "連線設定", style = MaterialTheme.typography.titleMedium)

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
