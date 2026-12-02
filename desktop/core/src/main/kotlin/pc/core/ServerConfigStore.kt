package pc.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * 桌面伺服器組態（儲存於 `~/.phantomcontrol/config.json`）。
 * 建議將 `listenHost` 限定於可信 LAN 或 Tailscale 介面位址（預設 `0.0.0.0`）。
 */
@Serializable
data class ServerConfig(
    val port: Int = DEFAULT_PORT,
    /** WebSocket `/pc` 監聽位址；正式環境建議限定於 LAN 或 Tailscale 網卡位址 */
    val listenHost: String = DEFAULT_LISTEN_HOST,
    /** 本機控制 HTTP `/api/...` 僅綁定 loopback，避免外部網段呼叫 */
    val apiListenHost: String = DEFAULT_API_LISTEN_HOST,
    /** scrcpy 執行檔路徑（空字串表示取系統 PATH 上之 `scrcpy`；不自動下載） */
    val scrcpyPath: String = "",
    /** 桌面介面語言：system / zh-TW / en */
    val language: String = "system",
) {
    companion object {
        const val DEFAULT_PORT: Int = 48071
        const val DEFAULT_LISTEN_HOST: String = "0.0.0.0"
        const val DEFAULT_API_LISTEN_HOST: String = "127.0.0.1"
    }
}

/**
 * 讀寫 `~/.phantomcontrol/config.json`，首次啟動時自動建立預設設定檔。
 */
class ServerConfigStore(
    private val configPath: Path = defaultConfigPath(),
) {
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun loadOrCreate(): ServerConfig {
        if (Files.exists(configPath)) {
            val raw = Files.readString(configPath, StandardCharsets.UTF_8)
            return json.decodeFromString(ServerConfig.serializer(), raw)
        }
        val defaultConfig = ServerConfig()
        save(defaultConfig)
        return defaultConfig
    }

    fun save(config: ServerConfig) {
        configPath.parent?.let { Files.createDirectories(it) }
        val encoded = json.encodeToString(ServerConfig.serializer(), config)
        Files.writeString(configPath, encoded, StandardCharsets.UTF_8)
    }

    companion object {
        fun defaultConfigPath(): Path =
            TokenStore.defaultDataDir().resolve("config.json")
    }
}
