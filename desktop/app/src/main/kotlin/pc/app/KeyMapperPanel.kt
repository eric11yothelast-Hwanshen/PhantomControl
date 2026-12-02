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
import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.core.KeyActionType
import pc.core.KeyBinding
import pc.core.KeyBindingDirection
import pc.core.KeyMapperService

/**
 * 跨端 KeyMapper 巨集面板：
 * - 雙向綁定清單（手機鍵 → Windows 動作／Windows 熱鍵 → 手機按鍵）
 * - 快速新增綁定、即時測試安全鍵（音量+/-、返回、首頁、媒體暫停）
 * - Windows 動作庫（列舉 `~/.phantomcontrol/actions/` 目錄內之 `.ps1` 白名單別名）
 */
@Composable
fun KeyMapperPanel(
    devices: List<DeviceSnapshot>,
    keyMapperService: KeyMapperService,
) {
    val config by keyMapperService.config.collectAsState()
    val lastEventLog by keyMapperService.lastEventLog.collectAsState()
    val onlineDevices = devices.filter { it.status == DeviceStatus.ONLINE }
    var selectedDeviceId by remember(onlineDevices) { mutableStateOf(onlineDevices.firstOrNull()?.deviceId) }
    var triggerInput by remember { mutableStateOf("CTRL+ALT+UP") }
    var actionValueInput by remember { mutableStateOf("KEYCODE_VOLUME_UP") }
    var direction by remember { mutableStateOf(KeyBindingDirection.PC_TO_PHONE) }
    var actionType by remember { mutableStateOf(KeyActionType.PHONE_KEY) }
    var aliases by remember { mutableStateOf(keyMapperService.actionWhitelist.listAliases()) }
    var statusText by remember { mutableStateOf("") }

    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("跨端 KeyMapper 巨集", style = MaterialTheme.typography.titleLarge)
        Text(
            "平台提示：Android MediaSession 捕捉藍牙媒體鍵在「其他媒體 App 正在播放」時會失效，屬系統平台限制；" +
                "安全鍵白名單預設禁用 KEYCODE_POWER。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text("最近事件：$lastEventLog", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)

        // 快速控制手機安全鍵
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("快速控制手機（安全鍵白名單）", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "音量+" to "KEYCODE_VOLUME_UP",
                        "音量-" to "KEYCODE_VOLUME_DOWN",
                        "返回" to "KEYCODE_BACK",
                        "首頁" to "KEYCODE_HOME",
                        "媒體播放/暫停" to "KEYCODE_MEDIA_PLAY_PAUSE",
                    ).forEach { (label, keyCode) ->
                        OutlinedButton(
                            enabled = selectedDeviceId != null,
                            onClick = {
                                val devId = selectedDeviceId ?: return@OutlinedButton
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        keyMapperService.triggerPhoneKey(devId, keyCode)
                                    }
                                    statusText = if (res.ok) "已送出 $keyCode" else "失敗：${res.error?.message}"
                                }
                            },
                        ) {
                            Text(label)
                        }
                    }
                }
                if (statusText.isNotEmpty()) {
                    Text(statusText, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        // 新增綁定區
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("新增雙向綁定", style = MaterialTheme.typography.titleSmall)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = {
                        direction = KeyBindingDirection.PC_TO_PHONE
                        actionType = KeyActionType.PHONE_KEY
                    }) {
                        Text(if (direction == KeyBindingDirection.PC_TO_PHONE) "[選中] Win→手機" else "Win→手機")
                    }
                    OutlinedButton(onClick = {
                        direction = KeyBindingDirection.PHONE_TO_PC
                        actionType = KeyActionType.PS1_ALIAS
                    }) {
                        Text(if (direction == KeyBindingDirection.PHONE_TO_PC) "[選中] 手機→Win" else "手機→Win")
                    }
                    OutlinedTextField(
                        value = triggerInput,
                        onValueChange = { triggerInput = it },
                        label = { Text("觸發鍵（如 CTRL+ALT+UP 或 MEDIA:DOUBLE_CLICK）") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = actionValueInput,
                        onValueChange = { actionValueInput = it },
                        label = { Text("動作值（鍵碼 / .ps1 別名 / SLEEP）") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    Button(
                        enabled = triggerInput.isNotBlank() && actionValueInput.isNotBlank(),
                        onClick = {
                            keyMapperService.addBinding(
                                KeyBinding(
                                    direction = direction,
                                    trigger = triggerInput.trim(),
                                    actionType = actionType,
                                    actionValue = actionValueInput.trim(),
                                    targetDeviceId = selectedDeviceId,
                                ),
                            )
                        },
                    ) {
                        Text("新增")
                    }
                }
            }
        }

        // Windows 動作庫白名單清單
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Windows 動作庫（${keyMapperService.actionWhitelist.actionsDir.absolutePath}）：" +
                    if (aliases.isEmpty()) "尚無 .ps1 別名腳本" else aliases.joinToString(", "),
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = { aliases = keyMapperService.actionWhitelist.listAliases() }) {
                Text("重新掃描動作庫")
            }
        }

        HorizontalDivider()

        // 綁定表
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(config.bindings, key = { it.id }) { binding ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(
                                "[${binding.direction.name}] ${binding.trigger}  →  ${binding.actionType.name}:${binding.actionValue}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            binding.targetDeviceId?.let {
                                Text("目標裝置：$it", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        OutlinedButton(onClick = { keyMapperService.removeBinding(binding.id) }) {
                            Text("移除")
                        }
                    }
                }
            }
        }
    }
}
