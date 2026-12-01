package pc.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServerConfigStoreTest {

    @Test
    fun createsDefaultConfigAndReloadsSavedValues() {
        val tempDir = Files.createTempDirectory("pc-config-test")
        val configPath = tempDir.resolve("config.json")
        try {
            val store = ServerConfigStore(configPath)
            val defaults = store.loadOrCreate()
            assertEquals(48071, defaults.port)
            assertEquals("0.0.0.0", defaults.listenHost)
            assertEquals("127.0.0.1", defaults.apiListenHost)
            assertTrue(Files.exists(configPath))

            val custom = ServerConfig(port = 49000, listenHost = "100.64.0.1", apiListenHost = "127.0.0.1")
            store.save(custom)
            assertEquals(custom, store.loadOrCreate())
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
