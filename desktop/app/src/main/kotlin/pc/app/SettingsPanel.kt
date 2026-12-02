package pc.app

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import pc.core.DesktopSettings
import pc.core.LanAddress
import pc.core.WindowsFirewallHelper
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

/**
 * 桌面端完整設定面板（20+ 項設定、支援分類收合與關鍵字搜尋、全字串經由 [DesktopStrings] 解析）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPanel(
    settings: DesktopSettings,
    lanAddresses: List<LanAddress>,
    onUpdateSettings: (DesktopSettings) -> Unit,
    onRegenerateToken: () -> Unit,
    onResetDefaults: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var portDraft by remember(settings.serverPort) { mutableStateOf(settings.serverPort.toString()) }
    var scrcpyDraft by remember(settings.scrcpyPath) { mutableStateOf(settings.scrcpyPath) }
    var showRegenConfirm by remember { mutableStateOf(false) }
    var firewallCopied by remember { mutableStateOf(false) }

    val firewallCmd = remember(settings.serverPort) {
        WindowsFirewallHelper.buildAddRuleCommand(settings.serverPort)
    }
    val spacing = if (settings.uiDensity == "compact") 8.dp else PhantomDesignTokens.SECTION_SPACING_DP.dp
    val query = searchQuery.trim().lowercase()

    fun matches(vararg keys: String): Boolean {
        if (query.isEmpty()) return true
        return keys.any { DesktopStrings.get(it).lowercase().contains(query) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text(DesktopStrings.s("dset_search_placeholder")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        // 1. 一般與外觀（語言、主題、介面密度、字級、減少動畫、記憶視窗尺寸）
        if (matches("settings_cat_general", "term_language", "dset_theme", "dset_density", "dset_font_scale", "reduce_motion", "dset_remember_window")) {
            DesktopCollapsibleCard(
                title = DesktopStrings.s("settings_cat_general"),
                reduceMotion = settings.reduceMotion,
                initialExpanded = true,
            ) {
                DesktopSettingHeader(DesktopStrings.s("term_language"), "")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppLanguage.entries.forEach { lang ->
                        val labelKey = when (lang) {
                            AppLanguage.SYSTEM -> "lang_system"
                            AppLanguage.ZH_TW -> "lang_zh_tw"
                            AppLanguage.EN -> "lang_en"
                        }
                        FilterChip(
                            selected = AppLanguage.fromCode(settings.language) == lang,
                            onClick = { onUpdateSettings(settings.copy(language = lang.code)) },
                            label = { Text(DesktopStrings.s(labelKey)) },
                        )
                    }
                }

                HorizontalDivider()
                DesktopSettingHeader(DesktopStrings.s("dset_theme"), DesktopStrings.s("dset_theme_desc"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.themeMode != "light",
                        onClick = { onUpdateSettings(settings.copy(themeMode = "dark")) },
                        label = { Text(DesktopStrings.s("theme_dark")) },
                    )
                    FilterChip(
                        selected = settings.themeMode == "light",
                        onClick = { onUpdateSettings(settings.copy(themeMode = "light")) },
                        label = { Text(DesktopStrings.s("theme_light")) },
                    )
                }

                DesktopSettingHeader(DesktopStrings.s("dset_density"), DesktopStrings.s("dset_density_desc"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.uiDensity == "standard",
                        onClick = { onUpdateSettings(settings.copy(uiDensity = "standard")) },
                        label = { Text(DesktopStrings.s("density_standard")) },
                    )
                    FilterChip(
                        selected = settings.uiDensity == "compact",
                        onClick = { onUpdateSettings(settings.copy(uiDensity = "compact")) },
                        label = { Text(DesktopStrings.s("density_compact")) },
                    )
                }

                DesktopSettingHeader(DesktopStrings.s("dset_font_scale"), DesktopStrings.s("dset_font_scale_desc"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.85f, 1.0f, 1.15f, 1.3f).forEach { scale ->
                        FilterChip(
                            selected = settings.fontScale == scale,
                            onClick = { onUpdateSettings(settings.copy(fontScale = scale)) },
                            label = { Text("${(scale * 100).toInt()}%") },
                        )
                    }
                }

                DesktopSwitchRow(
                    title = DesktopStrings.s("reduce_motion"),
                    subtitle = DesktopStrings.s("dset_reduce_motion_desc"),
                    checked = settings.reduceMotion,
                    onCheckedChange = { onUpdateSettings(settings.copy(reduceMotion = it)) },
                )

                DesktopSwitchRow(
                    title = DesktopStrings.s("dset_remember_window"),
                    subtitle = DesktopStrings.s("dset_remember_window_desc"),
                    checked = settings.rememberWindowBounds,
                    onCheckedChange = { onUpdateSettings(settings.copy(rememberWindowBounds = it)) },
                )
            }
        }

        // 2. 伺服器與緩衝（埠號、監聽介面、自動啟動、心跳間隔、遙測點數、Logcat 行數、防火牆指令）
        if (matches("settings_cat_server", "dset_port", "dset_listen_host", "dset_auto_start", "dset_heartbeat", "dset_telemetry_points", "dset_logcat_lines", "qr_firewall_title")) {
            DesktopCollapsibleCard(
                title = DesktopStrings.s("settings_cat_server"),
                reduceMotion = settings.reduceMotion,
                initialExpanded = true,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = portDraft,
                        onValueChange = { portDraft = it.filter(Char::isDigit) },
                        label = { Text(DesktopStrings.s("dset_port")) },
                        supportingText = { Text(DesktopStrings.s("dset_port_desc")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val parsed = portDraft.toIntOrNull()
                            if (parsed != null && parsed in 1024..65535) {
                                onUpdateSettings(settings.copy(serverPort = parsed))
                            }
                        },
                        shape = PhantomDesignTokens.ButtonShape,
                    ) {
                        Text(DesktopStrings.s("common_apply"))
                    }
                }

                DesktopSettingHeader(DesktopStrings.s("dset_listen_host"), DesktopStrings.s("dset_listen_host_desc"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val options = listOf("0.0.0.0") + lanAddresses.map { it.ipv4 }
                    options.distinct().forEach { hostOpt ->
                        FilterChip(
                            selected = settings.listenHost == hostOpt,
                            onClick = { onUpdateSettings(settings.copy(listenHost = hostOpt)) },
                            label = { Text(hostOpt) },
                        )
                    }
                }

                DesktopSwitchRow(
                    title = DesktopStrings.s("dset_auto_start"),
                    subtitle = DesktopStrings.s("dset_auto_start_desc"),
                    checked = settings.autoStartServer,
                    onCheckedChange = { onUpdateSettings(settings.copy(autoStartServer = it)) },
                )

                DesktopSettingHeader(DesktopStrings.s("dset_heartbeat"), DesktopStrings.s("dset_heartbeat_desc"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(3, 5, 10, 15).forEach { sec ->
                        FilterChip(
                            selected = settings.heartbeatIntervalSec == sec,
                            onClick = { onUpdateSettings(settings.copy(heartbeatIntervalSec = sec)) },
                            label = { Text("${sec}s") },
                        )
                    }
                }

                DesktopSettingHeader(DesktopStrings.s("dset_telemetry_points"), DesktopStrings.s("dset_telemetry_points_desc"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(60, 120, 200, 300).forEach { pts ->
                        FilterChip(
                            selected = settings.telemetryMaxPoints == pts,
                            onClick = { onUpdateSettings(settings.copy(telemetryMaxPoints = pts)) },
                            label = { Text("$pts") },
                        )
                    }
                }

                DesktopSettingHeader(DesktopStrings.s("dset_logcat_lines"), DesktopStrings.s("dset_logcat_lines_desc"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(500, 1000, 2000, 5000).forEach { lines ->
                        FilterChip(
                            selected = settings.logcatMaxLines == lines,
                            onClick = { onUpdateSettings(settings.copy(logcatMaxLines = lines)) },
                            label = { Text("$lines") },
                        )
                    }
                }

                HorizontalDivider()
                DesktopSettingHeader(DesktopStrings.s("qr_firewall_title"), DesktopStrings.s("qr_firewall_desc"))
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SelectionContainer {
                        Text(
                            text = firewallCmd,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
                OutlinedButton(
                    onClick = {
                        runCatching {
                            Toolkit.getDefaultToolkit().systemClipboard
                                .setContents(StringSelection(firewallCmd), null)
                            firewallCopied = true
                        }
                    },
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(DesktopStrings.s(if (firewallCopied) "qr_firewall_copied" else "qr_firewall_copy"))
                }
            }
        }

        // 3. 整合與工具（剪貼簿同步、全域快捷鍵、scrcpy 路徑）
        if (matches("settings_cat_features", "dset_clipboard_sync", "dset_hotkeys", "dset_scrcpy_path")) {
            DesktopCollapsibleCard(
                title = DesktopStrings.s("settings_cat_features"),
                reduceMotion = settings.reduceMotion,
                initialExpanded = false,
            ) {
                DesktopSwitchRow(
                    title = DesktopStrings.s("dset_clipboard_sync"),
                    subtitle = DesktopStrings.s("dset_clipboard_sync_desc"),
                    checked = settings.clipboardSyncEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(clipboardSyncEnabled = it)) },
                )
                DesktopSwitchRow(
                    title = DesktopStrings.s("dset_hotkeys"),
                    subtitle = DesktopStrings.s("dset_hotkeys_desc"),
                    checked = settings.globalHotkeysEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(globalHotkeysEnabled = it)) },
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = scrcpyDraft,
                        onValueChange = { scrcpyDraft = it },
                        label = { Text(DesktopStrings.s("dset_scrcpy_path")) },
                        supportingText = { Text(DesktopStrings.s("dset_scrcpy_path_desc")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = { onUpdateSettings(settings.copy(scrcpyPath = scrcpyDraft.trim())) },
                        shape = PhantomDesignTokens.ButtonShape,
                    ) {
                        Text(DesktopStrings.s("common_save"))
                    }
                }
            }
        }

        // 4. 更新與安全（自動檢查更新、更新通道、Token 重新產生、還原預設值）
        if (matches("settings_cat_security", "dset_auto_update", "dset_update_channel", "dset_regen_token", "dset_reset_defaults")) {
            DesktopCollapsibleCard(
                title = DesktopStrings.s("settings_cat_security"),
                reduceMotion = settings.reduceMotion,
                initialExpanded = false,
            ) {
                DesktopSwitchRow(
                    title = DesktopStrings.s("dset_auto_update"),
                    subtitle = DesktopStrings.s("dset_auto_update_desc"),
                    checked = settings.autoCheckUpdate,
                    onCheckedChange = { onUpdateSettings(settings.copy(autoCheckUpdate = it)) },
                )

                DesktopSettingHeader(DesktopStrings.s("dset_update_channel"), DesktopStrings.s("dset_update_channel_desc"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.updateChannel == "stable",
                        onClick = { onUpdateSettings(settings.copy(updateChannel = "stable")) },
                        label = { Text(DesktopStrings.s("channel_stable")) },
                    )
                    FilterChip(
                        selected = settings.updateChannel == "beta",
                        onClick = { onUpdateSettings(settings.copy(updateChannel = "beta")) },
                        label = { Text(DesktopStrings.s("channel_beta")) },
                    )
                }

                HorizontalDivider()
                DesktopSettingHeader(DesktopStrings.s("dset_regen_token"), DesktopStrings.s("dset_regen_token_desc"))
                OutlinedButton(
                    onClick = { showRegenConfirm = true },
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(DesktopStrings.s("dset_regen_token"))
                }

                HorizontalDivider()
                DesktopSettingHeader(DesktopStrings.s("dset_reset_defaults"), DesktopStrings.s("dset_reset_defaults_desc"))
                OutlinedButton(
                    onClick = onResetDefaults,
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(DesktopStrings.s("dset_reset_defaults"))
                }
            }
        }
    }

    if (showRegenConfirm) {
        AlertDialog(
            onDismissRequest = { showRegenConfirm = false },
            title = { Text(DesktopStrings.s("dset_regen_token")) },
            text = { Text(DesktopStrings.s("dset_regen_token_confirm")) },
            confirmButton = {
                Button(
                    onClick = {
                        showRegenConfirm = false
                        onRegenerateToken()
                    },
                ) {
                    Text(DesktopStrings.s("common_confirm"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRegenConfirm = false }) {
                    Text(DesktopStrings.s("common_cancel"))
                }
            },
        )
    }
}

@Composable
private fun DesktopCollapsibleCard(
    title: String,
    reduceMotion: Boolean,
    initialExpanded: Boolean,
    content: @Composable () -> Unit,
) {
    var expanded by remember(title) { mutableStateOf(initialExpanded) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .phantomHoverHighlight(!reduceMotion),
        shape = PhantomDesignTokens.CardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (reduceMotion) Modifier else Modifier.animateContentSize(PhantomDesignTokens.pageSpring()))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                )
            }
            if (expanded) {
                content()
            }
        }
    }
}

@Composable
private fun DesktopSettingHeader(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = title, style = MaterialTheme.typography.bodyLarge)
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DesktopSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
