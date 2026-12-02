package pc.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import pc.core.ClipboardDirection
import pc.core.ClipboardSyncState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 系統級剪貼簿雙向同步面板（P2-07）：
 * - 同步開關（開啟即對裝置啟用 UID 2000 剪貼簿監聽；關閉立即停止）
 * - 方向日誌（來自手機／送往手機＋時間戳＋內容預覽）
 */
@Composable
fun ClipboardPanel(
    state: ClipboardSyncState,
    onToggleEnabled: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val formatter = remember {
        DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault())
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
                Text(text = "系統級剪貼簿雙向同步", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = "最新者贏衝突策略＋300ms 同內容回聲抑制（預設同步至所有上線裝置）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = if (state.enabled) "同步已啟用" else "同步已停用", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = state.enabled, onCheckedChange = onToggleEnabled)
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = "同步方向日誌（${state.entries.size}）", style = MaterialTheme.typography.titleMedium)
                if (state.entries.isEmpty()) {
                    Text(
                        text = "尚無同步紀錄。開啟同步後，於手機或 Windows 複製文字即可自動同步。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(state.entries) { entry ->
                            val dirColor = when (entry.direction) {
                                ClipboardDirection.DEVICE_TO_DESKTOP -> MaterialTheme.colorScheme.primary
                                ClipboardDirection.DESKTOP_TO_DEVICE -> MaterialTheme.colorScheme.tertiary
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "[${entry.direction.label}] 裝置 ${entry.deviceId}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = dirColor,
                                    )
                                    Text(
                                        text = formatter.format(Instant.ofEpochMilli(entry.timestampMs)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    text = entry.textPreview,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                )
                                HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
