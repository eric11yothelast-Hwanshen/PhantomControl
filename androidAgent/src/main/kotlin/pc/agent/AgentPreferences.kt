package pc.agent

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import pc.agent.ui.AgentThemeMode
import pc.agent.ui.PhantomDesignTokens

/**
 * Android 端完整使用者設定（22 項，皆具備明確 key 與預設值，由 DataStore 持久化）。
 */
data class AgentPreferences(
    val languageMode: AppLanguageMode = AppLanguageMode.SYSTEM,
    val themeMode: AgentThemeMode = AgentThemeMode.DARK,
    val dynamicColor: Boolean = true,
    val deviceDisplayName: String = DEFAULT_DEVICE_NAME,
    val telemetryIntervalSec: Int = DEFAULT_TELEMETRY_INTERVAL_SEC,
    val heartbeatIntervalSec: Int = DEFAULT_HEARTBEAT_INTERVAL_SEC,
    val autoReconnect: Boolean = true,
    val keepAliveForegroundService: Boolean = false,
    val clipboardReportEnabled: Boolean = true,
    val bluetoothMediaKeyEnabled: Boolean = true,
    val fontScale: Float = DEFAULT_FONT_SCALE,
    val reduceMotion: Boolean = false,
    val cardCornerDp: Int = PhantomDesignTokens.CARD_CORNER_DP,
    val connectionNotificationEnabled: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    val autoCheckUpdate: Boolean = true,
    val updateChannel: String = DEFAULT_UPDATE_CHANNEL,
    val onboardingCompleted: Boolean = false,
    val screenOffPowerSave: Boolean = true,
) {
    fun normalized(): AgentPreferences = copy(
        telemetryIntervalSec = if (telemetryIntervalSec in ALLOWED_TELEMETRY_SEC) telemetryIntervalSec else DEFAULT_TELEMETRY_INTERVAL_SEC,
        heartbeatIntervalSec = heartbeatIntervalSec.coerceIn(2, 60),
        fontScale = fontScale.coerceIn(0.85f, 1.3f),
        cardCornerDp = if (cardCornerDp in ALLOWED_CORNER_DP) cardCornerDp else PhantomDesignTokens.CARD_CORNER_DP,
        updateChannel = if (updateChannel == "beta") "beta" else "stable",
    )

    companion object {
        const val DEFAULT_TELEMETRY_INTERVAL_SEC: Int = 2
        const val DEFAULT_HEARTBEAT_INTERVAL_SEC: Int = 5
        const val DEFAULT_FONT_SCALE: Float = 1.0f
        const val DEFAULT_UPDATE_CHANNEL: String = "stable"

        val ALLOWED_TELEMETRY_SEC: List<Int> = listOf(1, 2, 5, 10)
        val ALLOWED_FONT_SCALES: List<Float> = listOf(0.85f, 1.0f, 1.15f, 1.3f)
        val ALLOWED_CORNER_DP: List<Int> = listOf(8, 12, 16)

        val DEFAULT_DEVICE_NAME: String
            get() = runCatching { Build.MODEL?.takeIf { it.isNotBlank() } }.getOrNull() ?: "Android"
    }
}

/**
 * Android 端完整設定 DataStore 讀寫層。
 */
class AgentPreferencesStore(
    private val dataStore: DataStore<Preferences>,
) {
    val preferencesFlow: Flow<AgentPreferences> = dataStore.data.map { prefs ->
        AgentPreferences(
            languageMode = AppLanguageMode.fromCode(prefs[AgentSettingsStore.KEY_APP_LANGUAGE]),
            themeMode = AgentThemeMode.fromCode(prefs[KEY_THEME_MODE]),
            dynamicColor = prefs[KEY_DYNAMIC_COLOR] ?: true,
            deviceDisplayName = prefs[KEY_DEVICE_DISPLAY_NAME]?.takeIf { it.isNotBlank() }
                ?: AgentPreferences.DEFAULT_DEVICE_NAME,
            telemetryIntervalSec = prefs[KEY_TELEMETRY_INTERVAL_SEC] ?: AgentPreferences.DEFAULT_TELEMETRY_INTERVAL_SEC,
            heartbeatIntervalSec = prefs[KEY_HEARTBEAT_INTERVAL_SEC] ?: AgentPreferences.DEFAULT_HEARTBEAT_INTERVAL_SEC,
            autoReconnect = prefs[KEY_AUTO_RECONNECT] ?: true,
            keepAliveForegroundService = prefs[KEY_KEEP_ALIVE_FGS] ?: false,
            clipboardReportEnabled = prefs[KEY_CLIPBOARD_REPORT] ?: true,
            bluetoothMediaKeyEnabled = prefs[KEY_BT_MEDIA_KEY] ?: true,
            fontScale = prefs[KEY_FONT_SCALE] ?: AgentPreferences.DEFAULT_FONT_SCALE,
            reduceMotion = prefs[KEY_REDUCE_MOTION] ?: false,
            cardCornerDp = prefs[KEY_CARD_CORNER_DP] ?: PhantomDesignTokens.CARD_CORNER_DP,
            connectionNotificationEnabled = prefs[KEY_CONN_NOTIFICATION] ?: true,
            hapticFeedbackEnabled = prefs[KEY_HAPTIC_FEEDBACK] ?: true,
            autoCheckUpdate = prefs[KEY_AUTO_CHECK_UPDATE] ?: true,
            updateChannel = prefs[KEY_UPDATE_CHANNEL] ?: AgentPreferences.DEFAULT_UPDATE_CHANNEL,
            onboardingCompleted = prefs[KEY_ONBOARDING_COMPLETED] ?: false,
            screenOffPowerSave = prefs[KEY_SCREEN_OFF_POWER_SAVE] ?: true,
        ).normalized()
    }

    suspend fun save(prefsModel: AgentPreferences) {
        val clean = prefsModel.normalized()
        dataStore.edit { prefs ->
            prefs[AgentSettingsStore.KEY_APP_LANGUAGE] = clean.languageMode.code
            prefs[KEY_THEME_MODE] = clean.themeMode.code
            prefs[KEY_DYNAMIC_COLOR] = clean.dynamicColor
            prefs[KEY_DEVICE_DISPLAY_NAME] = clean.deviceDisplayName.trim()
            prefs[KEY_TELEMETRY_INTERVAL_SEC] = clean.telemetryIntervalSec
            prefs[KEY_HEARTBEAT_INTERVAL_SEC] = clean.heartbeatIntervalSec
            prefs[KEY_AUTO_RECONNECT] = clean.autoReconnect
            prefs[KEY_KEEP_ALIVE_FGS] = clean.keepAliveForegroundService
            prefs[KEY_CLIPBOARD_REPORT] = clean.clipboardReportEnabled
            prefs[KEY_BT_MEDIA_KEY] = clean.bluetoothMediaKeyEnabled
            prefs[KEY_FONT_SCALE] = clean.fontScale
            prefs[KEY_REDUCE_MOTION] = clean.reduceMotion
            prefs[KEY_CARD_CORNER_DP] = clean.cardCornerDp
            prefs[KEY_CONN_NOTIFICATION] = clean.connectionNotificationEnabled
            prefs[KEY_HAPTIC_FEEDBACK] = clean.hapticFeedbackEnabled
            prefs[KEY_AUTO_CHECK_UPDATE] = clean.autoCheckUpdate
            prefs[KEY_UPDATE_CHANNEL] = clean.updateChannel
            prefs[KEY_ONBOARDING_COMPLETED] = clean.onboardingCompleted
            prefs[KEY_SCREEN_OFF_POWER_SAVE] = clean.screenOffPowerSave
        }
    }

    suspend fun resetDefaults() {
        save(AgentPreferences())
    }

    companion object {
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val KEY_DEVICE_DISPLAY_NAME = stringPreferencesKey("device_display_name")
        val KEY_TELEMETRY_INTERVAL_SEC = intPreferencesKey("telemetry_interval_sec")
        val KEY_HEARTBEAT_INTERVAL_SEC = intPreferencesKey("heartbeat_interval_sec")
        val KEY_AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val KEY_KEEP_ALIVE_FGS = booleanPreferencesKey("keep_alive_fgs")
        val KEY_CLIPBOARD_REPORT = booleanPreferencesKey("clipboard_report")
        val KEY_BT_MEDIA_KEY = booleanPreferencesKey("bt_media_key")
        val KEY_FONT_SCALE = floatPreferencesKey("font_scale")
        val KEY_REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
        val KEY_CARD_CORNER_DP = intPreferencesKey("card_corner_dp")
        val KEY_CONN_NOTIFICATION = booleanPreferencesKey("conn_notification")
        val KEY_HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val KEY_AUTO_CHECK_UPDATE = booleanPreferencesKey("auto_check_update")
        val KEY_UPDATE_CHANNEL = stringPreferencesKey("update_channel")
        val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val KEY_SCREEN_OFF_POWER_SAVE = booleanPreferencesKey("screen_off_power_save")

        fun fromContext(context: Context): AgentPreferencesStore =
            AgentPreferencesStore(context.applicationContext.agentPrefsDataStore)
    }
}
