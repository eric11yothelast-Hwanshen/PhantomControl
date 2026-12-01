package pc.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import pc.core.Scene
import pc.core.SceneEngineState
import pc.core.ScenesConfig
import pc.shared.protocol.CommandRegistry

/**
 * 場景引擎與一鍵聯動管理面板：
 * - 顯示前景進程偵測狀態與自動觸發開關
 * - 各場景卡片提供一鍵觸發／一鍵還原與凍結套件清單編輯對話框
 * - 逐裝置顯示動作結果，4G 鎖定失敗時以黃色警示標記「此機型不支援自動鎖定」
 */
@Composable
fun ScenePanel(
    config: ScenesConfig,
    engineState: SceneEngineState,
    currentForegroundProcess: String?,
    onActivateScene: (Scene) -> Unit,
    onStopScene: () -> Unit,
    onToggleAutoTrigger: (Boolean) -> Unit,
    onUpdateFreezePackages: (sceneId: String, packages: List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editingScene by remember { mutableStateOf<Scene?>(null) }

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
                Text(
                    text = "場景引擎與一鍵聯動",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = "目前前景進程：${currentForegroundProcess ?: "（僅 Windows 支援或無前景視窗）"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = "IDE 自動觸發", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = config.autoTrigger.enabled,
                    onCheckedChange = onToggleAutoTrigger,
                )
                if (engineState.activeScene != null) {
                    OutlinedButton(onClick = onStopScene) {
                        Text("一鍵還原全部")
                    }
                }
            }
        }

        Text(
            text = "自動觸發監控清單：${config.autoTrigger.processNames.joinToString(", ")}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(config.scenes, key = { it.id }) { scene ->
                val isActive = engineState.activeScene?.id == scene.id
                SceneCard(
                    scene = scene,
                    isActive = isActive,
                    engineState = engineState,
                    onActivate = { onActivateScene(scene) },
                    onStop = onStopScene,
                    onEditFreezeList = { editingScene = scene },
                )
            }
        }
    }

    editingScene?.let { scene ->
        FreezePackagesDialog(
            scene = scene,
            onDismiss = { editingScene = null },
            onSave = { updated ->
                onUpdateFreezePackages(scene.id, updated)
                editingScene = null
            },
        )
    }
}

@Composable
private fun SceneCard(
    scene: Scene,
    isActive: Boolean,
    engineState: SceneEngineState,
    onActivate: () -> Unit,
    onStop: () -> Unit,
    onEditFreezeList: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = if (isActive) "${scene.name}（啟用中）" else scene.name,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val summary = buildList {
                        if (scene.lock4g) add("鎖定 4G")
                        if (scene.dnd) add("勿擾模式")
                        if (scene.freezePackages.isNotEmpty()) add("凍結 ${scene.freezePackages.size} 個套件")
                    }.ifEmpty { listOf("無動作") }.joinToString(" · ")
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onEditFreezeList) {
                        Text("編輯凍結清單")
                    }
                    if (isActive) {
                        Button(onClick = onStop) {
                            Text("一鍵還原")
                        }
                    } else {
                        Button(onClick = onActivate) {
                            Text("一鍵觸發")
                        }
                    }
                }
            }

            if (isActive && engineState.triggeredByProcess != null) {
                Text(
                    text = "由前景進程 ${engineState.triggeredByProcess} 自動觸發",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (isActive && engineState.deviceOutcomes.isNotEmpty()) {
                engineState.deviceOutcomes.values.forEach { devOutcome ->
                    Column(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "裝置：${devOutcome.deviceId}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        devOutcome.actions.forEach { act ->
                            val is4gUnsupported = act.action == CommandRegistry.NETWORK_SET_MODE && !act.applied
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "• ${act.action}：${act.message ?: if (act.ok) "成功" else "失敗"}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (is4gUnsupported) {
                                    Surface(
                                        color = Color(0xFFFFD54F),
                                        contentColor = Color(0xFF212121),
                                        shape = RoundedCornerShape(6.dp),
                                    ) {
                                        Text(
                                            text = "此機型不支援自動鎖定",
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FreezePackagesDialog(
    scene: Scene,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit,
) {
    var text by remember(scene.id) { mutableStateOf(scene.freezePackages.joinToString("\n")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("編輯凍結清單（${scene.name}）") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "每行輸入一個 Android 套件名稱（例如 com.facebook.katana）：",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val list = text.lines()
                        .flatMap { it.split(",") }
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                    onSave(list)
                },
            ) {
                Text("儲存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}
