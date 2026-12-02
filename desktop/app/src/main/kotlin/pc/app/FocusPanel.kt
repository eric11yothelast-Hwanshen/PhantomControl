package pc.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pc.core.FocusPhase
import pc.core.FocusSessionState

/**
 * 灰階專注番茄鐘面板（P2-08）：
 * - 大字體倒數計時器（25/5 循環）與開始／暫停／重設控制
 * - 前景白名單套件編輯（預設相機 App，前景時自動暫時還原彩色）
 * - 逐裝置顯示灰階套用狀態
 */
@Composable
fun FocusPanel(
    state: FocusSessionState,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onReset: () -> Unit,
    onUpdateWhitelist: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var whitelistText by remember(state.whitelist) {
        mutableStateOf(state.whitelist.joinToString("\n"))
    }

    val mins = state.remainingSeconds / 60
    val secs = state.remainingSeconds % 60
    val formattedTime = "%02d:%02d".format(mins, secs)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(text = "灰階專注番茄鐘", style = MaterialTheme.typography.headlineSmall)

        // 番茄鐘大字計時卡片
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "階段：${state.phase.label}｜已完成循環：${state.completedCycles}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = formattedTime,
                    fontSize = 64.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.phase == FocusPhase.IDLE || state.phase == FocusPhase.PAUSED) {
                        Button(onClick = onStart) {
                            Text(if (state.phase == FocusPhase.PAUSED) "繼續專注" else "開始專注（25 分鐘）")
                        }
                    } else {
                        Button(onClick = onPause) {
                            Text("暫停")
                        }
                    }
                    OutlinedButton(onClick = onReset) {
                        Text("重設並還原彩色")
                    }
                }
            }
        }

        // 前景白名單編輯區
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = "前景自動還原彩色白名單（每行一個套件名稱）", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = whitelistText,
                    onValueChange = { whitelistText = it },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        val list = whitelistText.lines()
                            .flatMap { it.split(",") }
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .distinct()
                        onUpdateWhitelist(list)
                    },
                ) {
                    Text("套用白名單")
                }
            }
        }

        // 各裝置灰階套用狀態
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(text = "各裝置灰階套用狀態", style = MaterialTheme.typography.titleMedium)
                if (state.deviceGrayscaleApplied.isEmpty()) {
                    Text(
                        text = "尚未對裝置套用灰階。開始專注後將自動同步所有上線裝置。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    state.deviceGrayscaleApplied.forEach { (devId, applied) ->
                        Text(
                            text = "• $devId：${if (applied) "灰階專注中" else "彩色（已還原）"}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}
