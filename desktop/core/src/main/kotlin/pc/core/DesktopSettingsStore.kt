package pc.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * 桌面端完整設定模型（儲存於 `~/.phantomcontrol/desktop_settings.json`，涵蓋 20+ 項可調設定）。
 */
@Serializable
data class DesktopSettings(
    val language: String = "system",
    val themeMode: String = "dark",
    val serverPort: Int = ServerConfig.DEFAULT_PORT,
    val listenHost: String = ServerConfig.DEFAULT_LISTEN_HOST,
    val autoStartServer: Boolean = true,
    val heartbeatIntervalSec: Int = 5,
    val telemetryMaxPoints: Int = TelemetryStore.REALTIME_CAPACITY,
    val logcatMaxLines: Int = LogcatBuffer.DEFAULT_CAPACITY,
    val clipboardSyncEnabled: Boolean = false,
    val globalHotkeysEnabled: Boolean = true,
    val scrcpyPath: String = "",
    val rememberWindowBounds: Boolean = true,
    val windowWidthDp: Int = 1220,
    val windowHeightDp: Int = 780,
    val reduceMotion: Boolean = false,
    val uiDensity: String = "standard",
    val fontScale: Float = 1.0f,
    val autoCheckUpdate: Boolean = true,
    val updateChannel: String = "stable",
) {
    fun normalized(): DesktopSettings = copy(
        serverPort = serverPort.coerceIn(1024, 65535),
        heartbeatIntervalSec = heartbeatIntervalSec.coerceIn(2, 60),
        telemetryMaxPoints = telemetryMaxPoints.coerceIn(10, TelemetryStore.MAX_POINTS_PER_DEVICE),
        logcatMaxLines = logcatMaxLines.coerceIn(100, LogcatBuffer.MAX_CAPACITY_LIMIT),
        windowWidthDp = windowWidthDp.coerceIn(800, 3840),
        windowHeightDp = windowHeightDp.coerceIn(600, 2160),
        fontScale = fontScale.coerceIn(0.85f, 1.3f),
        uiDensity = if (uiDensity == "compact") "compact" else "standard",
        updateChannel = if (updateChannel == "beta") "beta" else "stable",
    )
}

/**
 * 讀寫 `~/.phantomcontrol/desktop_settings.json` 的持久化儲存層。
 */
class DesktopSettingsStore(
    private val settingsPath: Path = defaultSettingsPath(),
) {
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun loadOrCreate(): DesktopSettings {
        if (Files.exists(settingsPath)) {
            val raw = runCatching { Files.readString(settingsPath, StandardCharsets.UTF_8) }.getOrNull()
            if (!raw.isNullOrBlank()) {
                val parsed = runCatching { json.decodeFromString(DesktopSettings.serializer(), raw) }.getOrNull()
                if (parsed != null) return parsed.normalized()
            }
        }
        val defaults = DesktopSettings()
        save(defaults)
        return defaults
    }

    fun save(settings: DesktopSettings) {
        val clean = settings.normalized()
        settingsPath.parent?.let { Files.createDirectories(it) }
        Files.writeString(settingsPath, json.encodeToString(DesktopSettings.serializer(), clean), StandardCharsets.UTF_8)
    }

    fun resetToDefaults(): DesktopSettings {
        val defaults = DesktopSettings()
        save(defaults)
        return defaults
    }

    companion object {
        fun defaultSettingsPath(): Path =
            TokenStore.defaultDataDir().resolve("desktop_settings.json")
    }
}
