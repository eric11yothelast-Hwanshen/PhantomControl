package pc.agent.ui

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import pc.agent.AgentConnectionConfig
import pc.agent.AgentPreferences
import pc.agent.AppLanguageMode
import pc.agent.ConnectionState
import pc.agent.R
import pc.agent.ShizukuStatus

/**
 * Android 端完整設定頁（22 項設定，全字串走 i18n 資源層，支援分類收合）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentSettingsScreen(
    preferences: AgentPreferences,
    savedConfig: AgentConnectionConfig,
    deviceId: String,
    shizukuStatus: ShizukuStatus,
    connectionState: ConnectionState,
    reduceMotion: Boolean,
    onUpdatePreferences: (AgentPreferences) -> Unit,
    onSelectLanguage: (AppLanguageMode) -> Unit,
    onClearToken: () -> Unit,
    onResetDefaults: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onReplayOnboarding: () -> Unit = {},
) {
    var showToken by rememberSaveable { mutableStateOf(false) }
    var deviceNameDraft by remember(preferences.deviceDisplayName) { mutableStateOf(preferences.deviceDisplayName) }
    var showBatteryGuide by rememberSaveable { mutableStateOf(false) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    val appearanceTitle = stringResource(R.string.settings_cat_appearance)
    val connectionTitle = stringResource(R.string.settings_cat_connection)
    val featuresTitle = stringResource(R.string.settings_cat_features)
    val updatesTitle = stringResource(R.string.settings_cat_updates)

    val showAppearance = AgentSettingsCategoryId.APPEARANCE.matchesQuery(searchQuery, appearanceTitle)
    val showConnection = AgentSettingsCategoryId.CONNECTION.matchesQuery(searchQuery, connectionTitle)
    val showFeatures = AgentSettingsCategoryId.FEATURES.matchesQuery(searchQuery, featuresTitle)
    val showUpdates = AgentSettingsCategoryId.UPDATES.matchesQuery(searchQuery, updatesTitle)
    val forceExpand = searchQuery.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(PhantomDesignTokens.SECTION_SPACING_DP.dp),
    ) {
        Text(
            text = stringResource(R.string.nav_settings),
            style = MaterialTheme.typography.headlineSmall,
        )

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text(stringResource(R.string.settings_search_placeholder)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        if (!showAppearance && !showConnection && !showFeatures && !showUpdates) {
            Text(
                text = stringResource(R.string.settings_search_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 1. 外觀與語言（6 項：語言、佈景主題、動態色彩、字級、減少動畫、卡片圓角）
        if (showAppearance) CollapsibleSettingsCategory(
            title = appearanceTitle,
            reduceMotion = reduceMotion,
            initialExpanded = true,
            forceExpanded = forceExpand,
        ) {
            SettingBlockLabel(stringResource(R.string.term_language), "")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = preferences.languageMode == AppLanguageMode.SYSTEM,
                    onClick = { onSelectLanguage(AppLanguageMode.SYSTEM) },
                    label = { Text(stringResource(R.string.lang_system)) },
                )
                FilterChip(
                    selected = preferences.languageMode == AppLanguageMode.ZH_TW,
                    onClick = { onSelectLanguage(AppLanguageMode.ZH_TW) },
                    label = { Text(stringResource(R.string.lang_zh_tw)) },
                )
                FilterChip(
                    selected = preferences.languageMode == AppLanguageMode.EN,
                    onClick = { onSelectLanguage(AppLanguageMode.EN) },
                    label = { Text(stringResource(R.string.lang_en)) },
                )
            }

            HorizontalDivider()
            SettingBlockLabel(stringResource(R.string.theme_title), "")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = preferences.themeMode == AgentThemeMode.DARK,
                    onClick = { onUpdatePreferences(preferences.copy(themeMode = AgentThemeMode.DARK)) },
                    label = { Text(stringResource(R.string.theme_dark)) },
                )
                FilterChip(
                    selected = preferences.themeMode == AgentThemeMode.LIGHT,
                    onClick = { onUpdatePreferences(preferences.copy(themeMode = AgentThemeMode.LIGHT)) },
                    label = { Text(stringResource(R.string.theme_light)) },
                )
                FilterChip(
                    selected = preferences.themeMode == AgentThemeMode.SYSTEM,
                    onClick = { onUpdatePreferences(preferences.copy(themeMode = AgentThemeMode.SYSTEM)) },
                    label = { Text(stringResource(R.string.theme_system)) },
                )
            }

            SettingSwitchRow(
                title = stringResource(R.string.dynamic_color_title),
                subtitle = stringResource(R.string.dynamic_color_desc),
                checked = preferences.dynamicColor,
                onCheckedChange = { onUpdatePreferences(preferences.copy(dynamicColor = it)) },
            )

            SettingBlockLabel(
                stringResource(R.string.pref_font_scale_title),
                stringResource(R.string.pref_font_scale_desc),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgentPreferences.ALLOWED_FONT_SCALES.forEach { scale ->
                    FilterChip(
                        selected = preferences.fontScale == scale,
                        onClick = { onUpdatePreferences(preferences.copy(fontScale = scale)) },
                        label = { Text("${(scale * 100).toInt()}%") },
                    )
                }
            }

            SettingSwitchRow(
                title = stringResource(R.string.reduce_motion_title),
                subtitle = stringResource(R.string.reduce_motion_desc),
                checked = preferences.reduceMotion,
                onCheckedChange = { onUpdatePreferences(preferences.copy(reduceMotion = it)) },
            )

            SettingBlockLabel(
                stringResource(R.string.pref_card_corner_title),
                stringResource(R.string.pref_card_corner_desc),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgentPreferences.ALLOWED_CORNER_DP.forEach { corner ->
                    FilterChip(
                        selected = preferences.cardCornerDp == corner,
                        onClick = { onUpdatePreferences(preferences.copy(cardCornerDp = corner)) },
                        label = { Text("${corner}dp") },
                    )
                }
            }
        }

        // 2. 連線與背景運作（6 項：裝置名稱、遙測間隔、心跳間隔、自動重連、前景服務、電池優化引導）
        if (showConnection) CollapsibleSettingsCategory(
            title = connectionTitle,
            reduceMotion = reduceMotion,
            initialExpanded = true,
            forceExpanded = forceExpand,
        ) {
            OutlinedTextField(
                value = deviceNameDraft,
                onValueChange = {
                    deviceNameDraft = it
                    onUpdatePreferences(preferences.copy(deviceDisplayName = it))
                },
                label = { Text(stringResource(R.string.pref_device_name_title)) },
                supportingText = { Text(stringResource(R.string.pref_device_name_desc)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            SettingBlockLabel(
                stringResource(R.string.pref_telemetry_interval_title),
                stringResource(R.string.pref_telemetry_interval_desc),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgentPreferences.ALLOWED_TELEMETRY_SEC.forEach { sec ->
                    FilterChip(
                        selected = preferences.telemetryIntervalSec == sec,
                        onClick = { onUpdatePreferences(preferences.copy(telemetryIntervalSec = sec)) },
                        label = { Text("${sec}s") },
                    )
                }
            }

            SettingBlockLabel(
                stringResource(R.string.pref_heartbeat_title),
                stringResource(R.string.pref_heartbeat_desc),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3, 5, 10, 15).forEach { sec ->
                    FilterChip(
                        selected = preferences.heartbeatIntervalSec == sec,
                        onClick = { onUpdatePreferences(preferences.copy(heartbeatIntervalSec = sec)) },
                        label = { Text("${sec}s") },
                    )
                }
            }

            SettingSwitchRow(
                title = stringResource(R.string.pref_auto_reconnect_title),
                subtitle = stringResource(R.string.pref_auto_reconnect_desc),
                checked = preferences.autoReconnect,
                onCheckedChange = { onUpdatePreferences(preferences.copy(autoReconnect = it)) },
            )

            SettingSwitchRow(
                title = stringResource(R.string.pref_keep_alive_title),
                subtitle = stringResource(R.string.pref_keep_alive_desc),
                checked = preferences.keepAliveForegroundService,
                onCheckedChange = { onUpdatePreferences(preferences.copy(keepAliveForegroundService = it)) },
            )

            SettingSwitchRow(
                title = stringResource(R.string.pref_screen_off_power_save_title),
                subtitle = stringResource(R.string.pref_screen_off_power_save_desc),
                checked = preferences.screenOffPowerSave,
                onCheckedChange = { onUpdatePreferences(preferences.copy(screenOffPowerSave = it)) },
            )

            HorizontalDivider()
            SettingBlockLabel(
                stringResource(R.string.pref_battery_opt_title),
                stringResource(R.string.pref_battery_opt_desc),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { showBatteryGuide = !showBatteryGuide },
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(stringResource(if (showBatteryGuide) R.string.btn_hide_guide else R.string.btn_view_guide))
                }
                Button(
                    onClick = onOpenBatterySettings,
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(stringResource(R.string.btn_open_battery_settings))
                }
            }
            AnimatedVisibility(visible = showBatteryGuide) {
                Text(
                    text = stringResource(R.string.pref_battery_opt_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 3. 功能與輸入（5 項：剪貼簿回報、藍牙媒體鍵、音量組合鍵無障礙、連線通知、震動回饋）
        if (showFeatures) CollapsibleSettingsCategory(
            title = featuresTitle,
            reduceMotion = reduceMotion,
            initialExpanded = false,
            forceExpanded = forceExpand,
        ) {
            SettingSwitchRow(
                title = stringResource(R.string.pref_clipboard_report_title),
                subtitle = stringResource(R.string.pref_clipboard_report_desc),
                checked = preferences.clipboardReportEnabled,
                onCheckedChange = { onUpdatePreferences(preferences.copy(clipboardReportEnabled = it)) },
            )
            SettingSwitchRow(
                title = stringResource(R.string.pref_bt_media_title),
                subtitle = stringResource(R.string.pref_bt_media_desc),
                checked = preferences.bluetoothMediaKeyEnabled,
                onCheckedChange = { onUpdatePreferences(preferences.copy(bluetoothMediaKeyEnabled = it)) },
            )
            SettingBlockLabel(
                stringResource(R.string.pref_vol_combo_title),
                stringResource(R.string.pref_vol_combo_desc),
            )
            OutlinedButton(
                onClick = onOpenAccessibilitySettings,
                shape = PhantomDesignTokens.ButtonShape,
            ) {
                Text(stringResource(R.string.btn_open_accessibility))
            }
            SettingSwitchRow(
                title = stringResource(R.string.pref_conn_notif_title),
                subtitle = stringResource(R.string.pref_conn_notif_desc),
                checked = preferences.connectionNotificationEnabled,
                onCheckedChange = { onUpdatePreferences(preferences.copy(connectionNotificationEnabled = it)) },
            )
            SettingSwitchRow(
                title = stringResource(R.string.pref_haptic_title),
                subtitle = stringResource(R.string.pref_haptic_desc),
                checked = preferences.hapticFeedbackEnabled,
                onCheckedChange = { onUpdatePreferences(preferences.copy(hapticFeedbackEnabled = it)) },
            )
        }

        // 4. 更新與診斷（6 項：自動檢查更新、更新通道、診斷資訊、Token 管理、重看新手引導、還原預設值）
        if (showUpdates) CollapsibleSettingsCategory(
            title = updatesTitle,
            reduceMotion = reduceMotion,
            initialExpanded = false,
            forceExpanded = forceExpand,
        ) {
            SettingSwitchRow(
                title = stringResource(R.string.pref_auto_update_title),
                subtitle = stringResource(R.string.pref_auto_update_desc),
                checked = preferences.autoCheckUpdate,
                onCheckedChange = { onUpdatePreferences(preferences.copy(autoCheckUpdate = it)) },
            )

            SettingBlockLabel(
                stringResource(R.string.pref_update_channel_title),
                stringResource(R.string.pref_update_channel_desc),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = preferences.updateChannel == "stable",
                    onClick = { onUpdatePreferences(preferences.copy(updateChannel = "stable")) },
                    label = { Text(stringResource(R.string.channel_stable)) },
                )
                FilterChip(
                    selected = preferences.updateChannel == "beta",
                    onClick = { onUpdatePreferences(preferences.copy(updateChannel = "beta")) },
                    label = { Text(stringResource(R.string.channel_beta)) },
                )
            }

            HorizontalDivider()
            SettingBlockLabel(
                stringResource(R.string.pref_diagnostics_title),
                stringResource(R.string.pref_diagnostics_desc),
            )
            OutlinedButton(
                onClick = { showDiagnostics = !showDiagnostics },
                shape = PhantomDesignTokens.ButtonShape,
            ) {
                Text(stringResource(if (showDiagnostics) R.string.btn_hide_guide else R.string.btn_view_guide))
            }
            AnimatedVisibility(visible = showDiagnostics) {
                Text(
                    text = "ID: $deviceId\nShizuku: ${shizukuStatus.name}\nConnection: ${connectionState::class.simpleName}\nHost: ${savedConfig.host}:${savedConfig.port}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider()
            SettingBlockLabel(
                stringResource(R.string.pref_token_mgmt_title),
                stringResource(R.string.pref_token_mgmt_desc),
            )
            if (showToken && savedConfig.authToken.isNotBlank()) {
                Text(
                    text = savedConfig.authToken,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { showToken = !showToken },
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(stringResource(if (showToken) R.string.btn_hide_token else R.string.btn_show_token))
                }
                OutlinedButton(
                    onClick = onClearToken,
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(stringResource(R.string.btn_clear_token))
                }
            }

            HorizontalDivider()
            SettingBlockLabel(
                stringResource(R.string.pref_replay_onboarding_title),
                stringResource(R.string.pref_replay_onboarding_desc),
            )
            OutlinedButton(
                onClick = onReplayOnboarding,
                shape = PhantomDesignTokens.ButtonShape,
            ) {
                Text(stringResource(R.string.btn_replay_onboarding))
            }

            HorizontalDivider()
            SettingBlockLabel(
                stringResource(R.string.pref_reset_defaults_title),
                stringResource(R.string.pref_reset_defaults_desc),
            )
            OutlinedButton(
                onClick = onResetDefaults,
                shape = PhantomDesignTokens.ButtonShape,
            ) {
                Text(stringResource(R.string.btn_reset_defaults))
            }
        }
    }
}

@Composable
private fun CollapsibleSettingsCategory(
    title: String,
    reduceMotion: Boolean,
    initialExpanded: Boolean,
    forceExpanded: Boolean = false,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable(title) { mutableStateOf(initialExpanded) }
    val isExpanded = forceExpanded || expanded
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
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
                    imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                )
            }
            if (isExpanded) {
                content()
            }
        }
    }
}

@Composable
private fun SettingBlockLabel(title: String, subtitle: String) {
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
private fun SettingSwitchRow(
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
