package pc.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.core.FileTransferProgress
import pc.core.FileTransferService
import pc.shared.protocol.AndroidDataPathGuard
import pc.shared.protocol.FileEntry
import java.io.File
import javax.swing.JFileChooser

/**
 * `/sdcard/Android/data` 與 `/sdcard/Android/obb` 私有目錄檔案管理器面板：
 * - 裝置選擇、根目錄切換與路徑麵包屑
 * - LazyColumn 樹狀瀏覽（點擊資料夾進入、返回上層）
 * - 上傳（檔案選擇器＋進度條）、下載（存檔對話框＋SHA-256 顯示）
 * - 刪除二次確認對話框（先顯示即將刪除的項目清單，確認後才呼叫 `confirmDelete`）
 */
@Composable
fun FileExplorerPanel(
    devices: List<DeviceSnapshot>,
    fileService: FileTransferService,
) {
    val onlineDevices = devices.filter { it.status == DeviceStatus.ONLINE }
    var selectedDeviceId by remember { mutableStateOf(onlineDevices.firstOrNull()?.deviceId) }
    var currentPath by remember { mutableStateOf(AndroidDataPathGuard.DATA_ROOT) }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var statusMessage by remember { mutableStateOf("請選擇裝置與目錄") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<FileTransferProgress?>(null) }
    var lastSha256 by remember { mutableStateOf<String?>(null) }

    var pendingDeletePath by remember { mutableStateOf<String?>(null) }
    var pendingDeleteItems by remember { mutableStateOf<List<String>>(emptyList()) }

    val scope = rememberCoroutineScope()

    LaunchedEffect(onlineDevices) {
        if (selectedDeviceId == null || onlineDevices.none { it.deviceId == selectedDeviceId }) {
            selectedDeviceId = onlineDevices.firstOrNull()?.deviceId
        }
    }

    fun refreshList(targetPath: String = currentPath) {
        val devId = selectedDeviceId ?: return
        scope.launch {
            busy = true
            statusMessage = "讀取目錄 $targetPath …"
            val (res, data) = withContext(Dispatchers.IO) {
                fileService.list(devId, targetPath)
            }
            if (res.ok && data != null) {
                currentPath = data.path
                entries = data.entries
                statusMessage = "共 ${data.entries.size} 個項目"
            } else {
                statusMessage = "讀取失敗：${res.error?.message ?: res.stderr.orEmpty()}"
            }
            busy = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("私有目錄檔案管理器（/Android/data 與 /obb）", style = MaterialTheme.typography.titleLarge)

        // 裝置與根目錄選擇列
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onlineDevices.isEmpty()) {
                Text("尚無上線裝置", color = MaterialTheme.colorScheme.error)
            } else {
                onlineDevices.forEach { dev ->
                    val selected = dev.deviceId == selectedDeviceId
                    if (selected) {
                        Button(onClick = { selectedDeviceId = dev.deviceId; refreshList() }) {
                            Text(dev.deviceInfo.model)
                        }
                    } else {
                        OutlinedButton(onClick = { selectedDeviceId = dev.deviceId; refreshList() }) {
                            Text(dev.deviceInfo.model)
                        }
                    }
                }
            }
            OutlinedButton(
                enabled = !busy && selectedDeviceId != null,
                onClick = { refreshList(AndroidDataPathGuard.DATA_ROOT) },
            ) {
                Text("Android/data")
            }
            OutlinedButton(
                enabled = !busy && selectedDeviceId != null,
                onClick = { refreshList(AndroidDataPathGuard.OBB_ROOT) },
            ) {
                Text("Android/obb")
            }
        }

        // 路徑麵包屑與操作按鈕
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val parentPath = currentPath.substringBeforeLast('/', "")
            val canGoUp = parentPath.isNotEmpty() && AndroidDataPathGuard.isWithinAllowedPrefix(parentPath)
            OutlinedButton(
                enabled = !busy && canGoUp,
                onClick = { refreshList(parentPath) },
            ) {
                Text("回上層")
            }
            Text(
                text = currentPath,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                enabled = !busy && selectedDeviceId != null,
                onClick = { refreshList() },
            ) {
                Text("重新整理")
            }
            Button(
                enabled = !busy && selectedDeviceId != null,
                onClick = {
                    val devId = selectedDeviceId ?: return@Button
                    val chooser = JFileChooser()
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        val localFile: File = chooser.selectedFile
                        val remoteTarget = "${currentPath.trimEnd('/')}/${localFile.name}"
                        scope.launch {
                            busy = true
                            progress = null
                            statusMessage = "上傳 ${localFile.name} …"
                            val res = withContext(Dispatchers.IO) {
                                fileService.upload(devId, localFile, remoteTarget) { p -> progress = p }
                            }
                            progress = null
                            busy = false
                            if (res.ok) {
                                statusMessage = "上傳完成：$remoteTarget"
                                refreshList()
                            } else {
                                statusMessage = "上傳失敗：${res.error?.message ?: res.stderr.orEmpty()}"
                            }
                        }
                    }
                },
            ) {
                Text("上傳檔案")
            }
        }

        // 進度與狀態列
        progress?.let { p ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(p.phase, style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(
                    progress = { (p.doneChunks.toFloat() / p.totalChunks.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Text(statusMessage, style = MaterialTheme.typography.bodySmall)
        lastSha256?.let { sha ->
            Text("最後下載 SHA-256：$sha", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }

        HorizontalDivider()

        // 目錄清單
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(entries, key = { it.name }) { entry ->
                val fullPath = "${currentPath.trimEnd('/')}/${entry.name}"
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = entry.isDirectory && !busy) {
                            refreshList(fullPath)
                        },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (entry.isDirectory) "[資料夾] ${entry.name}" else entry.name,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "${entry.permissions}  |  ${entry.sizeBytes} bytes  |  ${entry.modifiedTime}",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        if (!entry.isDirectory) {
                            OutlinedButton(
                                enabled = !busy && selectedDeviceId != null,
                                onClick = {
                                    val devId = selectedDeviceId ?: return@OutlinedButton
                                    val chooser = JFileChooser()
                                    chooser.selectedFile = File(entry.name)
                                    if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                                        val target = chooser.selectedFile
                                        scope.launch {
                                            busy = true
                                            statusMessage = "下載 ${entry.name} …"
                                            val (res, data) = withContext(Dispatchers.IO) {
                                                fileService.download(devId, fullPath, target)
                                            }
                                            busy = false
                                            if (res.ok && data != null) {
                                                lastSha256 = data.checksum
                                                statusMessage = "已下載至 ${target.absolutePath}（${data.totalBytes} bytes）"
                                            } else {
                                                statusMessage = "下載失敗：${res.error?.message ?: res.stderr.orEmpty()}"
                                            }
                                        }
                                    }
                                },
                            ) {
                                Text("下載")
                            }
                        }
                        OutlinedButton(
                            enabled = !busy && selectedDeviceId != null,
                            onClick = {
                                val devId = selectedDeviceId ?: return@OutlinedButton
                                scope.launch {
                                    busy = true
                                    val (res, preview) = withContext(Dispatchers.IO) {
                                        fileService.previewDelete(devId, fullPath)
                                    }
                                    busy = false
                                    if (res.ok && preview != null) {
                                        pendingDeletePath = preview.path
                                        pendingDeleteItems = preview.items
                                    } else {
                                        statusMessage = "無法取得刪除預覽：${res.error?.message ?: res.stderr.orEmpty()}"
                                    }
                                }
                            },
                        ) {
                            Text("刪除")
                        }
                    }
                }
            }
        }
    }

    // 二次確認對話框
    pendingDeletePath?.let { targetPath ->
        AlertDialog(
            onDismissRequest = { pendingDeletePath = null },
            title = { Text("確認刪除項目？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("即將刪除以下項目（使用結構化 rm / rm -r）：")
                    pendingDeleteItems.take(15).forEach { item ->
                        Text("• $item", style = MaterialTheme.typography.bodySmall)
                    }
                    if (pendingDeleteItems.size > 15) {
                        Text("… 共 ${pendingDeleteItems.size} 項", style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val devId = selectedDeviceId ?: return@Button
                        pendingDeletePath = null
                        scope.launch {
                            busy = true
                            val (res, _) = withContext(Dispatchers.IO) {
                                fileService.confirmDelete(devId, targetPath)
                            }
                            busy = false
                            if (res.ok) {
                                statusMessage = "已刪除：$targetPath"
                                refreshList()
                            } else {
                                statusMessage = "刪除失敗：${res.error?.message ?: res.stderr.orEmpty()}"
                            }
                        }
                    },
                ) {
                    Text("確認刪除")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePath = null }) {
                    Text("取消")
                }
            },
        )
    }
}
