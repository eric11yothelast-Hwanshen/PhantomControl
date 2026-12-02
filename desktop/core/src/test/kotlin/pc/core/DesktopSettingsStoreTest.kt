package pc.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DesktopSettingsStoreTest {

    @Test
    fun loadsDefaultsSavesAndResetsDesktopSettings() {
        val dir = Files.createTempDirectory("pc-desktop-settings")
        val store = DesktopSettingsStore(dir.resolve("desktop_settings.json"))

        val defaults = store.loadOrCreate()
        assertEquals("system", defaults.language)
        assertEquals("dark", defaults.themeMode)
        assertEquals(ServerConfig.DEFAULT_PORT, defaults.serverPort)
        assertEquals("0.0.0.0", defaults.listenHost)
        assertTrue(defaults.autoStartServer)
        assertEquals(5, defaults.heartbeatIntervalSec)
        assertEquals(60, defaults.telemetryMaxPoints)
        assertEquals(2000, defaults.logcatMaxLines)
        assertFalse(defaults.clipboardSyncEnabled)
        assertTrue(defaults.globalHotkeysEnabled)
        assertTrue(defaults.rememberWindowBounds)
        assertFalse(defaults.reduceMotion)
        assertEquals("standard", defaults.uiDensity)
        assertEquals(1.0f, defaults.fontScale)
        assertTrue(defaults.autoCheckUpdate)
        assertEquals("stable", defaults.updateChannel)

        val custom = defaults.copy(
            language = "en",
            themeMode = "light",
            serverPort = 50000,
            telemetryMaxPoints = 999, // clamped to 300
            logcatMaxLines = 3000,
            fontScale = 1.3f,
            uiDensity = "compact",
            updateChannel = "beta",
            reduceMotion = true,
        )
        store.save(custom)

        val reloaded = store.loadOrCreate()
        assertEquals("en", reloaded.language)
        assertEquals("light", reloaded.themeMode)
        assertEquals(50000, reloaded.serverPort)
        assertEquals(TelemetryStore.MAX_POINTS_PER_DEVICE, reloaded.telemetryMaxPoints)
        assertEquals(3000, reloaded.logcatMaxLines)
        assertEquals(1.3f, reloaded.fontScale)
        assertEquals("compact", reloaded.uiDensity)
        assertEquals("beta", reloaded.updateChannel)
        assertTrue(reloaded.reduceMotion)

        val reset = store.resetToDefaults()
        assertEquals(DesktopSettings(), reset)
    }

    @Test
    fun tokenStoreRegenerateReplacesTokenAndInvalidatesOld() {
        val dir = Files.createTempDirectory("pc-token-regen")
        val store = TokenStore(dir.resolve("token"))
        val first = store.getOrCreateToken()
        assertTrue(store.verify(first))

        val second = store.regenerateToken()
        assertEquals(64, second.length)
        assertNotEquals(first, second)
        assertFalse(store.verify(first))
        assertTrue(store.verify(second))
    }
}
