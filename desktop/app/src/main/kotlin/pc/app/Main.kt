package pc.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import pc.core.DeviceManager
import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.core.PcServer
import pc.core.ServerConfigStore
import pc.core.TokenStore
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 幻控 PhantomControl 桌面端最小戰情室視窗（Phase 1）：
 * 顯示伺服器狀態、Token、監聽埠位與已連線裝置清單，並提供啟動／停止控制。
 */
fun main() = application {
    val configStore = remember { ServerConfigStore() }
    val config = remember { configStore.loadOrCreate() }
    val tokenStore = remember { TokenStore() }
    val token = remember { tokenStore.getOrCreateToken() }
    val deviceManager = remember { DeviceManager() }
    val server = remember {
        PcServer(
            tokenStore = tokenStore,
            deviceManager = deviceManager,
            config = config,
        )
    }

    var running by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        server.start(wait = false)
        running = true
        onDispose {
            server.stop()
            running = false
        }
    }

    Window(
        onCloseRequest = {
            server.stop()
            exitApplication()
        },
        title = "幻控 PhantomControl Server",
        state = rememberWindowState(width = 760.dp, height = 560.dp),
    ) {
        val devices by deviceManager.devices.collectAsState()
        MaterialTheme(colorScheme = darkColorScheme()) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                ServerDashboard(
                    running = running,
                    host = config.listenHost,
                    port = config.port,
                    token = token,
                    devices = devices,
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
            }
        }
    }
}

@Composable
private fun ServerDashboard(
    running: Boolean,
    host: String,
    port: Int,
    token: String,
    devices: List<DeviceSnapshot>,
    onToggleServer: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = "幻控 PhantomControl 桌面伺服器",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = if (running) "狀態：執行中（ws://$host:$port/pc）" else "狀態：已停止",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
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

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(text = "連線驗證 Token（請貼至 Android Agent）", style = MaterialTheme.typography.titleMedium)
                SelectionContainer {
                    Text(
                        text = token,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    text = "監聽位址：$host:$port（建議僅於可信 LAN 或 Tailscale 使用）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Text(
            text = "已連線裝置（${devices.size}）",
            style = MaterialTheme.typography.titleMedium,
        )

        if (devices.isEmpty()) {
            Text(
                text = "尚無裝置上線。請於 Android Agent 填入主機位址、埠位與 Token 進行連線。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val formatter = remember {
                DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(devices, key = { it.deviceId }) { device ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "${device.deviceInfo.brand} ${device.deviceInfo.model} (${device.deviceId})",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            val statusText = when (device.status) {
                                DeviceStatus.ONLINE -> "線上"
                                DeviceStatus.OFFLINE -> "離線"
                                DeviceStatus.CONNECTING -> "連線中"
                            }
                            Text(
                                text = "狀態：$statusText｜Android ${device.deviceInfo.androidVersion}｜能力：${device.capabilities.joinToString(", ")}｜最後心跳：${formatter.format(Instant.ofEpochMilli(device.lastPongMs))}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
    }
}
