package pc.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import pc.core.ApkUploadProgress
import pc.core.ApkUploadSession
import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.shared.protocol.DisplaySetArgs
import pc.shared.protocol.DisplaySnapshot
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/**
 * 零喚醒維護面板（P2-05）：
 * - 靜默 APK 分塊安裝（256KB base64 分塊＋SHA-256 校驗＋進度條與 session 顯示）
 * - 快取清理（僅 `pm trim-caches`，UI 明示系統限制無法僅清單一 App 快取）
 * - 顯示設定（`wm size` / `wm density` / `refreshRate` 三欄位與一鍵還原快照）
 */
@Composable
fun MaintenancePanel(
    devices: List<DeviceSnapshot>,
    apkUploadSession: ApkUploadSession,
    modifier: Modifier = Modifier,
) {
    val onlineDevices = remember(devices) { devices.filter { it.status == DeviceStatus.ONLINE } }
    var selectedDeviceId by remember(onlineDevices) {
        mutableStateOf(onlineDevices.firstOrNull()?.deviceId)
    }

    var apkPath by remember { mutableStateOf("") }
    var uploadProgress by remember { mutableStateOf<ApkUploadProgress?>(null) }
    var installStatus by remember { mutableStateOf<String?>(null) }
    var installing by remember { mutableStateOf(false) }

    var cacheStatus by remember { mutableStateOf<String?>(null) }

    var wmSize by remember { mutableStateOf("") }
    var wmDensity by remember { mutableStateOf("") }
    var wmRefreshRate by remember { mutableStateOf("") }
    var displaySnapshot by remember { mutableStateOf<DisplaySnapshot?>(null) }
    var displayStatus by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(text = "靜默維護（APK 安裝／清快取／顯示設定）", style = MaterialTheme.typography.headlineSmall)

        // 裝置選擇列
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onlineDevices.isEmpty()) {
                Text(
                    text = "目前無上線裝置",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                onlineDevices.forEach { dev ->
                    FilterChip(
                        selected = selectedDeviceId == dev.deviceId,
                        onClick = { selectedDeviceId = dev.deviceId },
                        label = { Text("${dev.deviceInfo.brand} ${dev.deviceInfo.model}") },
                    )
                }
            }
        }

        // 1. 靜默 APK 安裝區
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(text = "熄屏靜默 APK 安裝（256KB 分塊＋SHA-256 校驗）", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = apkPath,
                        onValueChange = { apkPath = it },
                        label = { Text("本機 APK 檔案路徑（可直接貼上或拖放路徑）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = {
                            val dialog = FileDialog(null as Frame?, "選擇 APK 檔案", FileDialog.LOAD)
                            dialog.setFilenameFilter { _, name -> name.endsWith(".apk", ignoreCase = true) }
                            dialog.isVisible = true
                            if (dialog.directory != null && dialog.file != null) {
                                apkPath = File(dialog.directory, dialog.file).absolutePath
                            }
                        },
                    ) {
                        Text("選擇檔案")
                    }
                    Button(
                        enabled = selectedDeviceId != null && apkPath.isNotBlank() && !installing,
                        onClick = {
                            val devId = selectedDeviceId ?: return@Button
                            val file = File(apkPath.trim().trim('"'))
                            installing = true
                            installStatus = "開始分塊上傳 ${file.name}…"
                            scope.launch {
                                val (res, parsed) = withContext(Dispatchers.IO) {
                                    apkUploadSession.uploadAndInstall(
                                        deviceId = devId,
                                        apkFile = file,
                                        onProgress = { progress -> uploadProgress = progress },
                                    )
                                }
                                installing = false
                                installStatus = if (res.ok) {
                                    "安裝成功（session：${parsed?.session ?: "Success"}）"
                                } else {
                                    "安裝失敗：${res.error?.message ?: res.stderr ?: "未知錯誤"}"
                                }
                            }
                        },
                    ) {
                        Text(if (installing) "安裝中…" else "開始靜默安裝")
                    }
                }

                uploadProgress?.let { prog ->
                    val fraction = if (prog.totalChunks > 0) {
                        prog.sentChunks.toFloat() / prog.totalChunks.toFloat()
                    } else {
                        0f
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${prog.phase}（已送 ${prog.sentChunks} / ${prog.totalChunks} 塊）",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        LinearProgressIndicator(
                            progress = { fraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                        )
                    }
                }
                installStatus?.let {
                    Text(text = it, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // 2. 快取清理區
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = "系統快取釋放", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "系統限制無法僅清理單一 App 快取；本功能僅執行 pm trim-caches 999G 全域釋放，絕不呼叫 pm clear（不清除使用者資料）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        enabled = selectedDeviceId != null,
                        onClick = {
                            val devId = selectedDeviceId ?: return@Button
                            scope.launch {
                                cacheStatus = "正在執行 pm trim-caches…"
                                val (res, parsed) = apkUploadSession.clearCache(devId)
                                cacheStatus = if (res.ok) {
                                    val freed = parsed?.freedBytes?.let { "，釋放 $it bytes" } ?: ""
                                    "${parsed?.note ?: "完成"}$freed"
                                } else {
                                    "清理失敗：${res.error?.message}"
                                }
                            }
                        },
                    ) {
                        Text("釋放全域快取")
                    }
                    cacheStatus?.let { Text(text = it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }

        // 3. 顯示設定區（wm size / density / refreshRate）
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(text = "顯示參數設定（wm size / density / refreshRate）", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = wmSize,
                        onValueChange = { wmSize = it },
                        label = { Text("解析度（如 1920x1080）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = wmDensity,
                        onValueChange = { wmDensity = it.filter { ch -> ch.isDigit() } },
                        label = { Text("DPI（如 420）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = wmRefreshRate,
                        onValueChange = { wmRefreshRate = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("更新率 Hz（如 60 或 120）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = selectedDeviceId != null,
                        onClick = {
                            val devId = selectedDeviceId ?: return@Button
                            scope.launch {
                                val args = DisplaySetArgs(
                                    size = wmSize.trim().takeIf { it.isNotEmpty() },
                                    density = wmDensity.toIntOrNull(),
                                    refreshRate = wmRefreshRate.toFloatOrNull(),
                                    restore = false,
                                )
                                val (res, parsed) = apkUploadSession.setDisplay(devId, args)
                                if (res.ok) {
                                    displaySnapshot = parsed?.snapshot
                                    displayStatus = "已套用顯示設定（已快照原值）"
                                } else {
                                    displayStatus = "套用失敗：${res.error?.message}"
                                }
                            }
                        },
                    ) {
                        Text("套用顯示設定")
                    }
                    OutlinedButton(
                        enabled = selectedDeviceId != null,
                        onClick = {
                            val devId = selectedDeviceId ?: return@OutlinedButton
                            scope.launch {
                                val (res, _) = apkUploadSession.setDisplay(devId, DisplaySetArgs(restore = true))
                                displayStatus = if (res.ok) {
                                    displaySnapshot = null
                                    "已還原顯示設定至快照原值"
                                } else {
                                    "還原失敗：${res.error?.message}"
                                }
                            }
                        },
                    ) {
                        Text("一鍵還原快照")
                    }
                }
                displaySnapshot?.let { snap ->
                    Text(
                        text = "原值快照：size=${snap.size ?: "預設"}｜density=${snap.density ?: "預設"}｜refreshRate=${snap.refreshRate ?: "預設"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                displayStatus?.let {
                    Text(text = it, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
