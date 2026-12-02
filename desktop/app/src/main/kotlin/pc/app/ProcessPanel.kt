package pc.app

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.onClick
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.core.ProcessControlService
import pc.shared.protocol.AppOpEntry
import pc.shared.protocol.ProcessMemoryEntry

/**
 * AppOps 與 Force-Stop 管理面板：
 * - 可排序行程記憶體表格（點擊欄位切換排序）、搜尋框
 * - 右鍵或操作選單：強制停止／查看 AppOps／剝奪 RUN_IN_BACKGROUND 與 WAKE_LOCK（ignore）／還原（default）
 * - 破壞性動作執行前必經確認對話框
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProcessPanel(
    devices: List<DeviceSnapshot>,
    processService: ProcessControlService,
    modifier: Modifier = Modifier,
) {
    val onlineDevices = remember(devices) { devices.filter { it.status == DeviceStatus.ONLINE } }
    var selectedDeviceId by remember(onlineDevices) {
        mutableStateOf(onlineDevices.firstOrNull()?.deviceId)
    }
    var processes by remember { mutableStateOf<List<ProcessMemoryEntry>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var sortColumn by remember { mutableStateOf(ProcessSortColumn.RSS) }
    var ascending by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var confirmState by remember { mutableStateOf(ConfirmationFlowState()) }
    var appOpsDialogData by remember { mutableStateOf<Pair<String, List<AppOpEntry>>?>(null) }

    val scope = rememberCoroutineScope()

    fun refreshProcesses(devId: String?) {
        if (devId == null) return
        scope.launch {
            statusMessage = "正在讀取行程記憶體快照…"
            val (res, list) = processService.getProcesses(devId)
            if (res.ok) {
                processes = list
                statusMessage = "已更新 ${list.size} 個行程"
            } else {
                statusMessage = "讀取失敗：${res.error?.message ?: "未知錯誤"}"
            }
        }
    }

    LaunchedEffect(selectedDeviceId) {
        if (selectedDeviceId != null) {
            refreshProcesses(selectedDeviceId)
        }
    }

    val displayed = remember(processes, searchQuery, sortColumn, ascending) {
        ProcessTableFilter.apply(processes, searchQuery, sortColumn, ascending)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(text = "AppOps 與 Force-Stop 面板", style = MaterialTheme.typography.headlineSmall)
                statusMessage?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Button(
                onClick = { refreshProcesses(selectedDeviceId) },
                enabled = selectedDeviceId != null,
            ) {
                Text("重新整理")
            }
        }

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

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            label = { Text("搜尋套件名稱或 PID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        // 表格標頭
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SortableHeader("套件名稱", ProcessSortColumn.PACKAGE, sortColumn, ascending, Modifier.weight(3f)) {
                    if (sortColumn == it) ascending = !ascending else { sortColumn = it; ascending = true }
                }
                SortableHeader("PID", ProcessSortColumn.PID, sortColumn, ascending, Modifier.weight(1f)) {
                    if (sortColumn == it) ascending = !ascending else { sortColumn = it; ascending = true }
                }
                SortableHeader("RSS (MB)", ProcessSortColumn.RSS, sortColumn, ascending, Modifier.weight(1f)) {
                    if (sortColumn == it) ascending = !ascending else { sortColumn = it; ascending = false }
                }
                SortableHeader("PSS (MB)", ProcessSortColumn.PSS, sortColumn, ascending, Modifier.weight(1f)) {
                    if (sortColumn == it) ascending = !ascending else { sortColumn = it; ascending = false }
                }
                Text(
                    text = "操作（右鍵／按鈕）",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1.2f),
                )
            }
        }

        // 行程列表
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(displayed, key = { "${it.pid}-${it.packageName}" }) { entry ->
                var menuExpanded by remember { mutableStateOf(false) }

                Box {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onClick(
                                matcher = PointerMatcher.mouse(PointerButton.Secondary),
                                onClick = { menuExpanded = true },
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(entry.packageName, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(3f))
                        Text(entry.pid.toString(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Text("${"%.1f".format(entry.rssMb)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Text("${"%.1f".format(entry.pssMb)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Box(modifier = Modifier.weight(1.2f)) {
                            OutlinedButton(onClick = { menuExpanded = true }) {
                                Text("管理")
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("強制停止 (Force-Stop)") },
                                    onClick = {
                                        menuExpanded = false
                                        confirmState = confirmState.request(DestructiveProcessAction.ForceStop(entry.packageName))
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("查看 AppOps") },
                                    onClick = {
                                        menuExpanded = false
                                        val devId = selectedDeviceId ?: return@DropdownMenuItem
                                        scope.launch {
                                            val (res, ops) = processService.queryAppOps(devId, entry.packageName)
                                            if (res.ok) {
                                                appOpsDialogData = entry.packageName to ops
                                            } else {
                                                statusMessage = "查詢 AppOps 失敗：${res.error?.message}"
                                            }
                                        }
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("剝奪背景與喚醒鎖 (ignore)") },
                                    onClick = {
                                        menuExpanded = false
                                        confirmState = confirmState.request(
                                            DestructiveProcessAction.RevokeBackgroundAndWakeLock(entry.packageName),
                                        )
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("還原預設權限 (default)") },
                                    onClick = {
                                        menuExpanded = false
                                        confirmState = confirmState.request(
                                            DestructiveProcessAction.RestoreDefaultAppOps(entry.packageName),
                                        )
                                    },
                                )
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    // 破壞性操作確認對話框
    confirmState.pendingAction?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmState = confirmState.cancel() },
            title = { Text(action.title) },
            text = { Text(action.description) },
            confirmButton = {
                Button(
                    onClick = {
                        val (nextState, confirmed) = confirmState.confirm()
                        confirmState = nextState
                        val devId = selectedDeviceId
                        if (confirmed != null && devId != null) {
                            scope.launch {
                                when (confirmed) {
                                    is DestructiveProcessAction.ForceStop -> {
                                        val res = processService.forceStop(devId, confirmed.packageName)
                                        statusMessage = if (res.ok) "已強制停止 ${confirmed.packageName}" else "失敗：${res.error?.message}"
                                        refreshProcesses(devId)
                                    }

                                    is DestructiveProcessAction.RevokeBackgroundAndWakeLock -> {
                                        val r1 = processService.setAppOp(devId, confirmed.packageName, "RUN_IN_BACKGROUND", "ignore")
                                        val r2 = processService.setAppOp(devId, confirmed.packageName, "WAKE_LOCK", "ignore")
                                        statusMessage = if (r1.ok && r2.ok) {
                                            "已剝奪 ${confirmed.packageName} 背景與喚醒鎖權限"
                                        } else {
                                            "部分設定失敗：${r1.error?.message ?: r2.error?.message}"
                                        }
                                    }

                                    is DestructiveProcessAction.RestoreDefaultAppOps -> {
                                        val r1 = processService.setAppOp(devId, confirmed.packageName, "RUN_IN_BACKGROUND", "default")
                                        val r2 = processService.setAppOp(devId, confirmed.packageName, "WAKE_LOCK", "default")
                                        statusMessage = if (r1.ok && r2.ok) {
                                            "已還原 ${confirmed.packageName} 預設 AppOps"
                                        } else {
                                            "部分還原失敗：${r1.error?.message ?: r2.error?.message}"
                                        }
                                    }
                                }
                            }
                        }
                    },
                ) {
                    Text("確認執行")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmState = confirmState.cancel() }) {
                    Text("取消")
                }
            },
        )
    }

    // AppOps 檢視對話框
    appOpsDialogData?.let { (pkg, ops) ->
        AlertDialog(
            onDismissRequest = { appOpsDialogData = null },
            title = { Text("AppOps 清單：$pkg") },
            text = {
                if (ops.isEmpty()) {
                    Text("無覆寫中的 AppOps 項目。")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(ops, key = { it.op }) { item ->
                            Text(
                                text = "${item.op}：${item.mode}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { appOpsDialogData = null }) {
                    Text("關閉")
                }
            },
        )
    }
}

@Composable
private fun SortableHeader(
    label: String,
    column: ProcessSortColumn,
    activeColumn: ProcessSortColumn,
    ascending: Boolean,
    modifier: Modifier = Modifier,
    onClick: (ProcessSortColumn) -> Unit,
) {
    val arrow = if (activeColumn == column) (if (ascending) " ▲" else " ▼") else ""
    Text(
        text = "$label$arrow",
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier.clickable { onClick(column) },
    )
}
