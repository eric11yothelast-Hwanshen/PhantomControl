package pc.core

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * 執行期驗證 Token 儲存與常數時間比對。
 * 首次啟動時產生 32 bytes 隨機數（64 字元小寫 hex）並寫入 `~/.phantomcontrol/token`。
 */
class TokenStore(
    private val tokenPath: Path = defaultTokenPath(),
    private val secureRandom: SecureRandom = SecureRandom(),
) {
    @Volatile
    private var cachedToken: String? = null

    /**
     * 讀取或首次生成 64 字元 hex Token。
     */
    @Synchronized
    fun getOrCreateToken(): String {
        cachedToken?.let { return it }

        if (Files.exists(tokenPath)) {
            val existing = Files.readString(tokenPath, StandardCharsets.UTF_8).trim()
            if (existing.isNotEmpty()) {
                cachedToken = existing
                return existing
            }
        }

        val generated = generateHexToken()
        tokenPath.parent?.let { Files.createDirectories(it) }
        Files.writeString(tokenPath, generated, StandardCharsets.UTF_8)
        runCatching {
            Files.setPosixFilePermissions(tokenPath, PosixFilePermissions.fromString("rw-------"))
        }
        cachedToken = generated
        return generated
    }

    /**
     * 重新生成新的 64 字元 hex Token 並覆寫磁碟與快取（舊 Token 立即失效）。
     */
    @Synchronized
    fun regenerateToken(): String {
        val generated = generateHexToken()
        tokenPath.parent?.let { Files.createDirectories(it) }
        Files.writeString(tokenPath, generated, StandardCharsets.UTF_8)
        runCatching {
            Files.setPosixFilePermissions(tokenPath, PosixFilePermissions.fromString("rw-------"))
        }
        cachedToken = generated
        return generated
    }

    /**
     * 以常數時間（`MessageDigest.isEqual`）比對輸入 Token 是否與本機 Token 相符。
     */
    fun verify(candidate: String): Boolean {
        val expected = getOrCreateToken()
        val expectedBytes = expected.toByteArray(StandardCharsets.UTF_8)
        val candidateBytes = candidate.toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.isEqual(expectedBytes, candidateBytes)
    }

    private fun generateHexToken(): String {
        val bytes = ByteArray(TOKEN_BYTE_LENGTH)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString(separator = "") { b -> "%02x".format(b) }
    }

    companion object {
        const val TOKEN_BYTE_LENGTH: Int = 32
        const val TOKEN_HEX_LENGTH: Int = TOKEN_BYTE_LENGTH * 2

        fun defaultDataDir(): Path =
            Paths.get(System.getProperty("user.home"), ".phantomcontrol")

        fun defaultTokenPath(): Path =
            defaultDataDir().resolve("token")
    }
}
