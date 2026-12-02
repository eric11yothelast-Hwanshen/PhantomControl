package pc.agent

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * 統一的 Agent DataStore 實例（檔名 `agent.prefs`）。
 */
val Context.agentPrefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "agent.prefs")

/**
 * 裝置唯一識別碼管理：
 * 首次啟動時產生 UUID 並寫入 DataStore（key: `device_id`），後續啟動皆讀取同一組值。
 */
class DeviceIdentity(
    private val dataStore: DataStore<Preferences>,
    private val uuidGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    /**
     * 取得穩定的裝置識別碼；若尚未建立則生成並持久化。
     */
    suspend fun getOrCreateDeviceId(): String {
        val existing = dataStore.data.first()[KEY_DEVICE_ID]
        if (!existing.isNullOrBlank()) {
            return existing
        }
        var resolved = ""
        dataStore.edit { prefs ->
            val current = prefs[KEY_DEVICE_ID]
            if (current.isNullOrBlank()) {
                val created = uuidGenerator()
                prefs[KEY_DEVICE_ID] = created
                resolved = created
            } else {
                resolved = current
            }
        }
        return resolved
    }

    companion object {
        val KEY_DEVICE_ID = stringPreferencesKey("device_id")

        fun fromContext(context: Context): DeviceIdentity =
            DeviceIdentity(context.applicationContext.agentPrefsDataStore)
    }
}

/**
 * Server 連線組態（儲存於 `agent.prefs`）。
 */
data class AgentConnectionConfig(
    val host: String = "",
    val port: Int = DEFAULT_PORT,
    val authToken: String = "",
    val serverName: String = "",
) {
    val isReady: Boolean
        get() = host.isNotBlank() && port in 1..65535 && authToken.isNotBlank()

    companion object {
        const val DEFAULT_PORT: Int = 48071
    }
}

/**
 * 讀寫 Server host / port / authToken / serverName 設定的儲存層。
 */
class AgentSettingsStore(
    private val dataStore: DataStore<Preferences>,
) {
    val configFlow: Flow<AgentConnectionConfig> = dataStore.data.map { prefs ->
        AgentConnectionConfig(
            host = prefs[KEY_SERVER_HOST].orEmpty(),
            port = prefs[KEY_SERVER_PORT] ?: AgentConnectionConfig.DEFAULT_PORT,
            authToken = prefs[KEY_AUTH_TOKEN].orEmpty(),
            serverName = prefs[KEY_SERVER_NAME].orEmpty(),
        )
    }

    val languageModeFlow: Flow<AppLanguageMode> = dataStore.data.map { prefs ->
        AppLanguageMode.fromCode(prefs[KEY_APP_LANGUAGE])
    }

    suspend fun save(config: AgentConnectionConfig) {
        dataStore.edit { prefs ->
            prefs[KEY_SERVER_HOST] = config.host.trim()
            prefs[KEY_SERVER_PORT] = config.port
            prefs[KEY_AUTH_TOKEN] = config.authToken.trim()
            prefs[KEY_SERVER_NAME] = config.serverName.trim()
        }
    }

    suspend fun saveLanguageMode(mode: AppLanguageMode) {
        dataStore.edit { prefs ->
            prefs[KEY_APP_LANGUAGE] = mode.code
        }
    }

    companion object {
        val KEY_SERVER_HOST = stringPreferencesKey("server_host")
        val KEY_SERVER_PORT = intPreferencesKey("server_port")
        val KEY_AUTH_TOKEN = stringPreferencesKey("auth_token")
        val KEY_SERVER_NAME = stringPreferencesKey("server_name")
        val KEY_APP_LANGUAGE = stringPreferencesKey("app_language")

        fun fromContext(context: Context): AgentSettingsStore =
            AgentSettingsStore(context.applicationContext.agentPrefsDataStore)
    }
}
