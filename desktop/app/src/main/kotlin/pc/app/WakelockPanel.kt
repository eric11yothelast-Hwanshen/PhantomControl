package pc.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.core.WakelockDiff
import pc.core.WakelockHunterService
import pc.shared.protocol.PowerFieldAvailability
import pc.shared.protocol.PowerSnapshotResult

/**
 * 喚醒鎖獵殺 v2 面板：
 * - Wakelock 排序表與 Canvas 長條視覺化
 * - 可疑套件置頂、一鍵剝權（二次確認＋快取原值）與一鍵還原
 * - 剝權前後量化對比區（Canvas 自繪）
 * - 資料可得性圖例（版本受限欄位灰化誠實標示）與 batterystats 耗時警語
 */
@Composable
fun WakelockPanel(
    devices: List<DeviceSnapshot>,
    wakelockService: WakelockHunterService,
) {
    val onlineDevices = devices.filter { it.status == DeviceStatus.ONLINE }
    var selectedDeviceId by remember(onlineDevices) { mutableStateOf(onlineDevices.firstOrNull()?.deviceId) }
    var currentSnapshot by remember { mutableStateOf<PowerSnapshotResult?>(null) }
    var lastDiff by remember { mutableStateOf<WakelockDiff?>(null) }
    var statusText by remember { mutableStateOf("請點擊「掃描喚醒鎖」取得系統級電源快照") }
    var loading by remember { mutableStateOf(false) }
    var confirmStripPkg by remember { mutableStateOf<String?>(null) }
    var strippedVersion by remember { mutableStateOf(0) }

    val scope = rememberCoroutineScope()

    fun scan(includeBatteryStats: Boolean) {
        val devId = selectedDeviceId ?: return
        scope.launch {
            loading = true
            statusText = if (includeBatteryStats) {
                "正在執行 dumpsys power + batterystats --charged（首次執行可能耗時 10 秒以上）…"
            } else {
                "正在讀取 dumpsys power …"
            }
            val (res, parsed) = withContext(Dispatchers.IO) {
                wakelockService.capturePowerSnapshot(devId, includeBatteryStats)
            }
            loading = false
            if (res.ok && parsed != null) {
                currentSnapshot = parsed
                statusText = "已取得 ${parsed.wakelocks.size} 筆喚醒鎖（mWakefulness=${parsed.wakefulness ?: "N/A"}）"
            } else {
                statusText = "掃描失敗：${res.error?.message ?: res.stderr.orEmpty()}"
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("喚醒鎖獵殺 v2（Wakelock Hunter）", style = MaterialTheme.typography.titleLarge)

        // 操作列
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(enabled = !loading && selectedDeviceId != null, onClick = { scan(includeBatteryStats = false) }) {
                Text("掃描喚醒鎖")
            }
            OutlinedButton(enabled = !loading && selectedDeviceId != null, onClick = { scan(includeBatteryStats = true) }) {
                Text("深層掃描（含 batterystats，耗時 >10s）")
            }
            Text(statusText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }

        if (loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        // 資料可得性圖例（版本受限欄位灰化標示）
        currentSnapshot?.availability?.let { avail ->
            AvailabilityLegend(avail)
        }

        // 剝權前後量化對比區（Canvas 自繪）
        lastDiff?.let { diff ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("剝權前後對比：${diff.packageName}", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "喚醒鎖數量：${diff.beforeWakelockCount} → ${diff.afterWakelockCount}（Δ ${diff.deltaWakelockCount}） | " +
                            "總持有時間：${diff.beforeHeldMs?.let { "${it}ms" } ?: "N/A"} → ${diff.afterHeldMs?.let { "${it}ms" } ?: "N/A"} | " +
                            "喚醒次數：${diff.beforeWakeups?.toString() ?: "N/A"} → ${diff.afterWakeups?.toString() ?: "N/A"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    val maxVal = maxOf(
                        diff.beforeHeldMs ?: diff.beforeWakelockCount.toLong(),
                        diff.afterHeldMs ?: diff.afterWakelockCount.toLong(),
                        1L,
                    ).toFloat()
                    val beforeRatio = (diff.beforeHeldMs ?: diff.beforeWakelockCount.toLong()).toFloat() / maxVal
                    val afterRatio = (diff.afterHeldMs ?: diff.afterWakelockCount.toLong()).toFloat() / maxVal
                    Canvas(modifier = Modifier.fillMaxWidth().height(36.dp)) {
                        drawRect(
                            color = Color(0xFFE57373),
                            topLeft = Offset(0f, 4f),
                            size = Size(size.width * beforeRatio.coerceIn(0.02f, 1f), 12f),
                        )
                        drawRect(
                            color = Color(0xFF81C784),
                            topLeft = Offset(0f, 20f),
                            size = Size(size.width * afterRatio.coerceIn(0.02f, 1f), 12f),
                        )
                    }
                }
            }
        }

        // 可疑套件與已剝權還原清單
        val snapshot = currentSnapshot
        if (snapshot != null) {
            val suspicious = remember(snapshot) { WakelockHunterService.rankSuspiciousPackages(snapshot) }
            val strippedList = remember(selectedDeviceId, strippedVersion) {
                selectedDeviceId?.let { wakelockService.getStrippedPackages(it) }.orEmpty()
            }

            if (suspicious.isNotEmpty() || strippedList.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("可疑套件置頂與一鍵剝權／還原", style = MaterialTheme.typography.titleSmall)
                        suspicious.take(5).forEach { s ->
                            val isStripped = selectedDeviceId?.let {
                                wakelockService.getStripSnapshot(it, s.packageName) != null
                            } == true
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${s.packageName} — ${s.wakelockCount} 個鎖 / ${s.totalHeldMs?.let { "${it}ms" } ?: "時長 N/A"} / 喚醒 ${s.totalWakeups?.toString() ?: "N/A"}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (!isStripped) {
                                        Button(
                                            enabled = !loading,
                                            onClick = { confirmStripPkg = s.packageName },
                                        ) {
                                            Text("一鍵剝權")
                                        }
                                    } else {
                                        OutlinedButton(
                                            enabled = !loading,
                                            onClick = {
                                                val devId = selectedDeviceId ?: return@OutlinedButton
                                                val snap = wakelockService.getStripSnapshot(devId, s.packageName)
                                                scope.launch {
                                                    loading = true
                                                    val (_, afterSnap) = withContext(Dispatchers.IO) {
                                                        wakelockService.capturePowerSnapshot(devId)
                                                    }
                                                    loading = false
                                                    val before = snap?.beforeSnapshot
                                                    if (before != null && afterSnap != null) {
                                                        lastDiff = WakelockHunterService.computeDiff(
                                                            s.packageName,
                                                            before,
                                                            afterSnap,
                                                        )
                                                        currentSnapshot = afterSnap
                                                    }
                                                }
                                            },
                                        ) {
                                            Text("重新對比")
                                        }
                                        OutlinedButton(
                                            enabled = !loading,
                                            onClick = {
                                                val devId = selectedDeviceId ?: return@OutlinedButton
                                                scope.launch {
                                                    loading = true
                                                    val (_, msg) = withContext(Dispatchers.IO) {
                                                        wakelockService.restorePackage(devId, s.packageName)
                                                    }
                                                    loading = false
                                                    strippedVersion++
                                                    statusText = msg
                                                }
                                            },
                                        ) {
                                            Text("一鍵還原")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            // Wakelock 明細排序表＋Canvas 長條視覺化
            val maxHeld = (snapshot.wakelocks.mapNotNull { it.heldMs }.maxOrNull() ?: 1L).coerceAtLeast(1L)
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(snapshot.wakelocks) { entry ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                "[${entry.type}] ${entry.tag}  (${entry.packageName ?: "uid=${entry.uid ?: "N/A"}"})",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "持有：${entry.heldMs?.let { "${it}ms" } ?: "N/A（版本受限）"} | " +
                                    "PID：${entry.pid?.toString() ?: "N/A"} | " +
                                    "喚醒次數：${entry.wakeupCount?.toString() ?: "N/A"}",
                                style = MaterialTheme.typography.labelSmall,
                            )
                            val ratio = if (entry.heldMs != null) (entry.heldMs!!.toFloat() / maxHeld.toFloat()).coerceIn(0.03f, 1f) else 0f
                            Canvas(modifier = Modifier.fillMaxWidth().height(8.dp)) {
                                drawRect(color = Color(0xFF2C2C2C), size = size)
                                if (ratio > 0f) {
                                    drawRect(
                                        color = Color(0xFFFFB74D),
                                        size = Size(size.width * ratio, size.height),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 二次確認剝權對話框
    confirmStripPkg?.let { pkg ->
        AlertDialog(
            onDismissRequest = { confirmStripPkg = null },
            title = { Text("確認剝奪背景喚醒權限？") },
            text = {
                Text("即將把 $pkg 的 RUN_IN_BACKGROUND 與 WAKE_LOCK 設為 ignore。系統會先快取原始權限值，隨時可一鍵還原。")
            },
            confirmButton = {
                Button(onClick = {
                    val devId = selectedDeviceId ?: return@Button
                    confirmStripPkg = null
                    scope.launch {
                        loading = true
                        val (ok, msg) = withContext(Dispatchers.IO) {
                            wakelockService.stripPackage(devId, pkg, currentSnapshot)
                        }
                        loading = false
                        strippedVersion++
                        statusText = msg
                        if (ok) {
                            val snap = wakelockService.getStripSnapshot(devId, pkg)
                            val (_, afterSnap) = withContext(Dispatchers.IO) {
                                wakelockService.capturePowerSnapshot(devId)
                            }
                            val before = snap?.beforeSnapshot
                            if (before != null && afterSnap != null) {
                                lastDiff = WakelockHunterService.computeDiff(pkg, before, afterSnap)
                                currentSnapshot = afterSnap
                            }
                        }
                    }
                }) {
                    Text("確認剝權")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmStripPkg = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun AvailabilityLegend(avail: PowerFieldAvailability) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AvailabilityChip("mWakefulness", avail.wakefulness)
        AvailabilityChip("Wake Locks", avail.wakeLocks)
        AvailabilityChip("持有時長", avail.heldDuration)
        AvailabilityChip("BatteryStats 喚醒次數", avail.batteryStatsWakeups)
    }
}

@Composable
private fun AvailabilityChip(label: String, available: Boolean) {
    Text(
        text = if (available) "● $label" else "○ $label（不支援／未掃描）",
        style = MaterialTheme.typography.labelSmall,
        color = if (available) MaterialTheme.colorScheme.primary else Color.Gray,
    )
}
