package pc.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TokenStoreTest {

    @Test
    fun generates64HexTokenAndPersistsAcrossInstances() {
        val tempDir = Files.createTempDirectory("pc-token-test")
        val tokenPath = tempDir.resolve("token")
        try {
            val store1 = TokenStore(tokenPath)
            val token1 = store1.getOrCreateToken()
            assertEquals(TokenStore.TOKEN_HEX_LENGTH, token1.length)
            assertTrue(token1.all { it in '0'..'9' || it in 'a'..'f' })

            val store2 = TokenStore(tokenPath)
            val token2 = store2.getOrCreateToken()
            assertEquals(token1, token2)

            assertTrue(store2.verify(token1))
            assertFalse(store2.verify("0".repeat(TokenStore.TOKEN_HEX_LENGTH)))
            assertFalse(store2.verify("short"))
            assertFalse(store2.verify(""))
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
