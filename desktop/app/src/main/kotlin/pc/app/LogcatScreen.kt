package pc.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.core.LogcatService
import pc.shared.protocol.EventLogcat

private val LOG_LEVELS = listOf("V", "D", "I", "W", "E")

/**
 * Logcat 即時串流與 Crash 高亮介面（P2-06）：
 * - 左側裝置選擇與訂閱／退訂控制
 * - 層級過濾 chips（V/D/I/W/E）、關鍵字搜尋框、暫停／繼續、清屏、自動捲動開關
 * - `E`/`F` 紅色、`W` 黃色、`FATAL EXCEPTION` 與 `AndroidRuntime` 紅色粗體高亮
 */
@Composable
fun LogcatScreen(
    devices: List<DeviceSnapshot>,
    logcatService: LogcatService,
    modifier: Modifier = Modifier,
) {
    val onlineDevices = remember(devices) { devices.filter { it.status == DeviceStatus.ONLINE } }
    var selectedDeviceId by remember(onlineDevices) {
        mutableStateOf(onlineDevices.firstOrNull()?.deviceId)
    }
    var activeSubByDevice by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var minLevel by remember { mutableStateOf("V") }
    var keyword by remember { mutableStateOf("") }
    var paused by remember { mutableStateOf(false) }
    var autoScroll by remember { mutableStateOf(true) }
    var statusText by remember { mutableStateOf<String?>(null) }

    val allLogs by logcatService.buffer.logsBySubscription.collectAsState()
    var frozenSnapshot by remember { mutableStateOf<List<EventLogcat>>(emptyList()) }

    val currentSubId = selectedDeviceId?.let { activeSubByDevice[it] }
    val liveLogs = remember(allLogs, currentSubId, selectedDeviceId, minLevel, keyword) {
        if (currentSubId != null) {
            logcatService.buffer.query(
                deviceId = selectedDeviceId,
                subscriptionId = currentSubId,
                minLevel = minLevel,
                keyword = keyword,
                limit = 2000,
            )
        } else {
            emptyList()
        }
    }
    val displayedLogs = if (paused) frozenSnapshot else liveLogs

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(displayedLogs.size, autoScroll, paused) {
        if (autoScroll && !paused && displayedLogs.isNotEmpty()) {
            listState.scrollToItem(displayedLogs.lastIndex)
        }
    }

    Row(modifier = modifier.fillMaxSize()) {
        // 左側裝置選擇欄
        Column(
            modifier = Modifier
                .width(210.dp)
                .fillMaxHeight()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = "裝置清單", style = MaterialTheme.typography.titleMedium)
            if (onlineDevices.isEmpty()) {
                Text(
                    text = "無上線裝置",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                onlineDevices.forEach { dev ->
                    val subscribed = activeSubByDevice.containsKey(dev.deviceId)
                    FilterChip(
                        selected = selectedDeviceId == dev.deviceId,
                        onClick = { selectedDeviceId = dev.deviceId },
                        label = {
                            Text(
                                text = "${dev.deviceInfo.model}${if (subscribed) " ●" else ""}",
                                maxLines = 1,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (selectedDeviceId != null) {
                val devId = selectedDeviceId!!
                val subId = activeSubByDevice[devId]
                if (subId == null) {
                    Button(
                        onClick = {
                            scope.launch {
                                statusText = "訂閱 Logcat 中…"
                                val (res, newSubId) = logcatService.subscribe(
                                    deviceId = devId,
                                    level = minLevel,
                                    filter = keyword.takeIf { it.isNotBlank() },
                                )
                                if (res.ok && newSubId != null) {
                                    activeSubByDevice = activeSubByDevice + (devId to newSubId)
                                    statusText = "已訂閱（$newSubId）"
                                } else {
                                    statusText = "訂閱失敗：${res.error?.message}"
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("開始訂閱")
                    }
                } else {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                logcatService.unsubscribe(devId, subId)
                                activeSubByDevice = activeSubByDevice - devId
                                statusText = "已退訂並關閉進程"
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("停止退訂")
                    }
                }
            }

            statusText?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        VerticalDivider()

        // 右側日誌檢視區
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LOG_LEVELS.forEach { lvl ->
                    FilterChip(
                        selected = minLevel == lvl,
                        onClick = { minLevel = lvl },
                        label = { Text(lvl) },
                    )
                }
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    label = { Text("關鍵字 / Tag 過濾") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = {
                        if (!paused) {
                            frozenSnapshot = liveLogs
                            paused = true
                        } else {
                            paused = false
                        }
                    },
                ) {
                    Text(if (paused) "繼續" else "暫停")
                }
                OutlinedButton(
                    onClick = {
                        currentSubId?.let { logcatService.buffer.clear(it) }
                        frozenSnapshot = emptyList()
                    },
                ) {
                    Text("清屏")
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(text = "自動捲動", style = MaterialTheme.typography.labelSmall)
                    Switch(checked = autoScroll, onCheckedChange = { autoScroll = it })
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF101216))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(displayedLogs, key = { it.msgId }) { evt ->
                    val isCrash = evt.line.contains("FATAL EXCEPTION", ignoreCase = true) ||
                        evt.tag.equals("AndroidRuntime", ignoreCase = true)
                    val color = when {
                        isCrash -> Color(0xFFFF5252)
                        evt.level.equals("E", true) || evt.level.equals("F", true) -> Color(0xFFFF6E6E)
                        evt.level.equals("W", true) -> Color(0xFFFFD54F)
                        else -> Color(0xFFD8DEE9)
                    }
                    Text(
                        text = evt.line,
                        color = color,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (isCrash) FontWeight.Bold else FontWeight.Normal,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}
