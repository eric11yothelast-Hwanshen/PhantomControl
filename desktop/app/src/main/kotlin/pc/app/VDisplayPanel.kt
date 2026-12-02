package pc.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pc.core.AdbDeviceStatus
import pc.core.CommandRouter
import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.core.VDisplayManager
import pc.core.VDisplayState
import pc.shared.protocol.VDisplayCreateArgs
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import javax.swing.JFileChooser

/**
 * 虛擬副屏單 App 串流面板（scrcpy 3.0+ Tier A）：
 * - `scrcpyPath` 設定（檔案選擇器＋官方下載指引，絕不自動下載）
 * - ADB 狀態檢查（與 Shizuku 通道相互獨立，明確區分未授權狀態）與無線偵錯配對指引
 * - 套件選擇（從已連線裝置 `pm list packages` 或手輸）、解析度/DPI 預設（1920x1080 / 320）、一鍵啟動與結束
 */
@Composable
fun VDisplayPanel(
    devices: List<DeviceSnapshot>,
    commandRouter: CommandRouter,
    vDisplayManager: VDisplayManager,
    scrcpyPath: String,
    onUpdateScrcpyPath: (String) -> Unit,
) {
    val sessions by vDisplayManager.sessions.collectAsState()
    val onlineDevices = devices.filter { it.status == DeviceStatus.ONLINE }
    var selectedDeviceId by remember(onlineDevices) { mutableStateOf(onlineDevices.firstOrNull()?.deviceId) }

    var adbDevices by remember { mutableStateOf<List<AdbDeviceStatus>>(emptyList()) }
    var adbStatusText by remember { mutableStateOf("尚未檢查 ADB 連線（scrcpy 需要 ADB 授權，與 Shizuku 通道相互獨立）") }
    var pairHostPort by remember { mutableStateOf("192.168.1.100:37000") }
    var connectHostPort by remember { mutableStateOf("192.168.1.100:5555") }

    var packageName by remember { mutableStateOf("com.android.settings") }
    var fetchedPackages by remember { mutableStateOf<List<String>>(emptyList()) }
    var widthText by remember { mutableStateOf("1920") }
    var heightText by remember { mutableStateOf("1080") }
    var dpiText by remember { mutableStateOf("320") }
    var statusMessage by remember { mutableStateOf("") }

    val scope = rememberCoroutineScope()

    fun copyToClipboard(text: String) {
        runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        }
        statusMessage = "已複製指令：$text"
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("虛擬副屏單 App 串流（scrcpy 3.0+ Tier A）", style = MaterialTheme.typography.titleLarge)

        // 1. scrcpy 執行檔設定
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("scrcpy 執行檔設定（不隨倉庫內建，請自行安裝 scrcpy 3.0+）", style = MaterialTheme.typography.titleSmall)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (scrcpyPath.isBlank()) "目前使用系統 PATH 上之 scrcpy" else "路徑：$scrcpyPath",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = {
                        val chooser = JFileChooser()
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                            onUpdateScrcpyPath(chooser.selectedFile.absolutePath)
                        }
                    }) {
                        Text("選擇 scrcpy")
                    }
                    OutlinedButton(onClick = { copyToClipboard(VDisplayManager.OFFICIAL_DOWNLOAD_URL) }) {
                        Text("複製官方下載連結")
                    }
                }
            }
        }

        // 2. ADB 連線與無線偵錯引導
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("ADB 連線引導（與 Shizuku 通道獨立）", style = MaterialTheme.typography.titleSmall)
                    OutlinedButton(onClick = {
                        scope.launch {
                            val res = withContext(Dispatchers.IO) { vDisplayManager.checkAdbDevices() }
                            res.onSuccess { list ->
                                adbDevices = list
                                adbStatusText = when {
                                    list.isEmpty() -> "未偵測到 ADB 裝置（即使 Shizuku 已連線，scrcpy 仍須 USB 或無線 ADB 授權）"
                                    list.any { it.state == "unauthorized" } ->
                                        "偵測到未授權 ADB 裝置：${list.joinToString { "${it.serial}(${it.state})" }}，請於手機畫面點選允許 USB 偵錯"
                                    else -> "ADB 已就緒：${list.joinToString { "${it.serial}(${it.state})" }}"
                                }
                            }.onFailure { e ->
                                adbStatusText = "找不到 adb 指令：${e.message}"
                            }
                        }
                    }) {
                        Text("檢查 adb devices")
                    }
                }
                Text(adbStatusText, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = pairHostPort,
                        onValueChange = { pairHostPort = it },
                        label = { Text("無線配對 IP:Port") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    OutlinedButton(onClick = { copyToClipboard("adb pair $pairHostPort") }) {
                        Text("複製配對指令")
                    }
                    OutlinedTextField(
                        value = connectHostPort,
                        onValueChange = { connectHostPort = it },
                        label = { Text("無線連線 IP:Port") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    OutlinedButton(onClick = { copyToClipboard("adb connect $connectHostPort") }) {
                        Text("複製連線指令")
                    }
                }
            }
        }

        // 3. 虛擬副屏啟動參數
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("啟動設定（scrcpy 將開啟獨立視窗，關閉視窗即銷毀虛擬顯示器）", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = packageName,
                        onValueChange = { packageName = it },
                        label = { Text("目標套件名稱") },
                        modifier = Modifier.weight(2f),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = widthText,
                        onValueChange = { widthText = it },
                        label = { Text("寬度") },
                        modifier = Modifier.weight(0.7f),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = heightText,
                        onValueChange = { heightText = it },
                        label = { Text("高度") },
                        modifier = Modifier.weight(0.7f),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = dpiText,
                        onValueChange = { dpiText = it },
                        label = { Text("DPI") },
                        modifier = Modifier.weight(0.6f),
                        singleLine = true,
                    )
                    OutlinedButton(
                        enabled = selectedDeviceId != null,
                        onClick = {
                            val devId = selectedDeviceId ?: return@OutlinedButton
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    commandRouter.execShell(devId, "pm list packages -3")
                                }
                                if (res.ok) {
                                    fetchedPackages = res.stdout.orEmpty()
                                        .lines()
                                        .map { it.trim().removePrefix("package:") }
                                        .filter { it.isNotEmpty() }
                                        .sorted()
                                    statusMessage = "已讀取 ${fetchedPackages.size} 個第三方套件"
                                } else {
                                    statusMessage = "讀取套件清單失敗：${res.error?.message}"
                                }
                            }
                        },
                    ) {
                        Text("讀取套件")
                    }
                    Button(onClick = {
                        val w = widthText.toIntOrNull() ?: 1920
                        val h = heightText.toIntOrNull() ?: 1080
                        val dpi = dpiText.toIntOrNull() ?: 320
                        val serial = adbDevices.firstOrNull { it.state == "device" }?.serial
                        val res = vDisplayManager.create(
                            scrcpyPath = scrcpyPath,
                            args = VDisplayCreateArgs(
                                width = w,
                                height = h,
                                dpi = dpi,
                                packageName = packageName.trim(),
                                adbSerial = serial,
                            ),
                        )
                        res.onSuccess {
                            statusMessage = "已啟動虛擬副屏 ${it.displayId}（${packageName.trim()}）"
                        }.onFailure { e ->
                            statusMessage = "啟動失敗：${e.message}"
                        }
                    }) {
                        Text("啟動副屏")
                    }
                }
                if (fetchedPackages.isNotEmpty()) {
                    Text(
                        "已偵測套件（點擊快速填入）：${fetchedPackages.take(6).joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        fetchedPackages.take(5).forEach { pkg ->
                            OutlinedButton(onClick = { packageName = pkg }) {
                                Text(pkg.substringAfterLast('.'))
                            }
                        }
                    }
                }
                if (statusMessage.isNotEmpty()) {
                    Text(statusMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        HorizontalDivider()

        // 4. 進行中／歷史虛擬副屏清單
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(sessions.values.toList(), key = { it.displayId }) { s ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                "${s.displayId}  |  ${s.packageName}  (${s.width}x${s.height} @ ${s.dpi}dpi)",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "狀態：${s.state.name}${s.message?.let { " — $it" }.orEmpty()}",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        if (s.state == VDisplayState.RUNNING || s.state == VDisplayState.STARTING) {
                            OutlinedButton(onClick = { vDisplayManager.destroy(s.displayId) }) {
                                Text("結束副屏")
                            }
                        }
                    }
                }
            }
        }
    }
}
