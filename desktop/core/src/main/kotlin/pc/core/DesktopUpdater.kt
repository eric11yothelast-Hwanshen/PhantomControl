package pc.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Duration

/**
 * GitHub Release 解析結果（桌面端更新器使用）。
 */
data class DesktopReleaseCandidate(
    val tagName: String,
    val version: String,
    val prerelease: Boolean,
    val htmlUrl: String,
    val installerAssetName: String?,
    val installerDownloadUrl: String?,
    val sha256DownloadUrl: String?,
)

sealed interface DesktopUpdateCheckResult {
    data object UpToDate : DesktopUpdateCheckResult
    data class UpdateAvailable(val release: DesktopReleaseCandidate) : DesktopUpdateCheckResult
    data class ManualDownloadOnly(val release: DesktopReleaseCandidate) : DesktopUpdateCheckResult
    data object SilentSkip : DesktopUpdateCheckResult
    data class Failed(val message: String) : DesktopUpdateCheckResult
}

sealed interface DesktopUpdateInstallResult {
    data class LaunchedInstaller(val installerFile: File) : DesktopUpdateInstallResult
    data class ChecksumMismatch(val expected: String, val actual: String) : DesktopUpdateInstallResult
    data class ManualRequired(val releaseUrl: String) : DesktopUpdateInstallResult
    data class Failed(val message: String) : DesktopUpdateInstallResult
}

/**
 * 語意化版本比較與 SHA-256 校驗純函數工具（fail-closed 模式）。
 */
object ReleaseUpdateUtils {
    private val SETUP_EXE_PATTERN = Regex("""^PhantomControl-Setup-.+\.exe$""", RegexOption.IGNORE_CASE)
    private val HEX_64_PATTERN = Regex("""\b([0-9a-fA-F]{64})\b""")

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    /**
     * 比較兩個語意化版本（例如 `0.2.0` vs `0.1.1`、`0.2.0` > `0.2.0-rc1`）。
     * 回傳 >0 表示 [candidate] 較新，0 表示相等，<0 表示較舊。
     */
    fun compareVersions(candidate: String, current: String): Int {
        val cNorm = normalizeVersion(candidate)
        val curNorm = normalizeVersion(current)
        val cBase = cNorm.substringBefore('-')
        val curBase = curNorm.substringBefore('-')
        val cParts = cBase.split('.').map { it.toIntOrNull() ?: 0 }
        val curParts = curBase.split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(cParts.size, curParts.size)
        for (i in 0 until maxLen) {
            val a = cParts.getOrElse(i) { 0 }
            val b = curParts.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        val cPre = cNorm.contains('-')
        val curPre = curNorm.contains('-')
        return when {
            !cPre && curPre -> 1
            cPre && !curPre -> -1
            else -> cNorm.compareTo(curNorm)
        }
    }

    fun isNewer(candidate: String, current: String): Boolean =
        compareVersions(candidate, current) > 0

    fun extractSha256Hex(rawText: String?): String? =
        rawText?.let { HEX_64_PATTERN.find(it)?.groupValues?.getOrNull(1)?.lowercase() }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifySha256FailClosed(file: File, expectedSha256Text: String?): Boolean {
        val expected = extractSha256Hex(expectedSha256Text) ?: return false
        if (!file.isFile) return false
        val actual = computeSha256(file)
        return actual.equals(expected, ignoreCase = true)
    }

    /**
     * 從 GitHub Releases API 回應 JSON（單物件或陣列）依通道解析最新版本。
     * - `stable`：排除 prerelease 與 draft。
     * - `beta`：允許 prerelease，排除 draft。
     */
    fun parseDesktopRelease(
        rawJson: String,
        channel: String,
    ): DesktopReleaseCandidate? {
        val json = Json { ignoreUnknownKeys = true }
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return null
        val allowPrerelease = channel.equals("beta", ignoreCase = true)

        val candidates: List<JsonObject> = when (root) {
            is JsonObject -> listOf(root)
            is JsonArray -> root.mapNotNull { it as? JsonObject }
            else -> emptyList()
        }

        val chosen = candidates.firstOrNull { obj ->
            val draft = obj["draft"]?.jsonPrimitive?.booleanOrNull ?: false
            val pre = obj["prerelease"]?.jsonPrimitive?.booleanOrNull ?: false
            !draft && (allowPrerelease || !pre)
        } ?: return null

        val tagName = chosen["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (tagName.isBlank()) return null
        val htmlUrl = chosen["html_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val prerelease = chosen["prerelease"]?.jsonPrimitive?.booleanOrNull ?: false
        val assets = chosen["assets"]?.jsonArray?.mapNotNull { it as? JsonObject }.orEmpty()

        val installerAsset = assets.firstOrNull { asset ->
            val name = asset["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            SETUP_EXE_PATTERN.matches(name)
        }
        val installerName = installerAsset?.get("name")?.jsonPrimitive?.contentOrNull
        val installerUrl = installerAsset?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
        val shaAsset = installerName?.let { name ->
            assets.firstOrNull { asset ->
                asset["name"]?.jsonPrimitive?.contentOrNull.equals("$name.sha256", ignoreCase = true)
            }
        }
        val shaUrl = shaAsset?.get("browser_download_url")?.jsonPrimitive?.contentOrNull

        return DesktopReleaseCandidate(
            tagName = tagName,
            version = normalizeVersion(tagName),
            prerelease = prerelease,
            htmlUrl = htmlUrl,
            installerAssetName = installerName,
            installerDownloadUrl = installerUrl,
            sha256DownloadUrl = shaUrl,
        )
    }
}

/**
 * 桌面端更新檢查與 fail-closed SHA-256 校驗安裝器。
 */
class DesktopUpdater(
    private val currentVersion: String = CURRENT_DESKTOP_VERSION,
    private val repoSlug: String = REPO_SLUG,
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build(),
) {
    fun checkForUpdate(channel: String): DesktopUpdateCheckResult {
        val url = if (channel.equals("beta", ignoreCase = true)) {
            "https://api.github.com/repos/$repoSlug/releases?per_page=10"
        } else {
            "https://api.github.com/repos/$repoSlug/releases/latest"
        }
        val response = runCatching {
            val req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "PhantomControl-Desktop/$currentVersion")
                .timeout(Duration.ofSeconds(15))
                .GET()
                .build()
            httpClient.send(req, HttpResponse.BodyHandlers.ofString())
        }.getOrElse {
            return DesktopUpdateCheckResult.SilentSkip
        }

        if (response.statusCode() == 403 || response.statusCode() == 429 || response.statusCode() == 404) {
            return DesktopUpdateCheckResult.SilentSkip
        }
        if (response.statusCode() !in 200..299) {
            return DesktopUpdateCheckResult.Failed("HTTP ${response.statusCode()}")
        }

        val release = ReleaseUpdateUtils.parseDesktopRelease(response.body(), channel)
            ?: return DesktopUpdateCheckResult.UpToDate
        if (!ReleaseUpdateUtils.isNewer(release.version, currentVersion)) {
            return DesktopUpdateCheckResult.UpToDate
        }
        return if (release.installerDownloadUrl != null && release.sha256DownloadUrl != null) {
            DesktopUpdateCheckResult.UpdateAvailable(release)
        } else {
            DesktopUpdateCheckResult.ManualDownloadOnly(release)
        }
    }

    fun downloadVerifyAndLaunch(
        release: DesktopReleaseCandidate,
        onProgress: (Float) -> Unit = {},
    ): DesktopUpdateInstallResult {
        val installerUrl = release.installerDownloadUrl
        val shaUrl = release.sha256DownloadUrl
        val fileName = release.installerAssetName
        if (installerUrl == null || shaUrl == null || fileName == null) {
            return DesktopUpdateInstallResult.ManualRequired(release.htmlUrl)
        }

        val shaText = runCatching {
            val req = HttpRequest.newBuilder()
                .uri(URI.create(shaUrl))
                .header("User-Agent", "PhantomControl-Desktop/$currentVersion")
                .timeout(Duration.ofSeconds(15))
                .GET()
                .build()
            val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString())
            if (resp.statusCode() in 200..299) resp.body() else null
        }.getOrNull()

        val expectedHex = ReleaseUpdateUtils.extractSha256Hex(shaText)
            ?: return DesktopUpdateInstallResult.ManualRequired(release.htmlUrl)

        val updateDir = Files.createTempDirectory("phantomcontrol-update").toFile()
        val targetFile = File(updateDir, fileName)

        try {
            val req = HttpRequest.newBuilder()
                .uri(URI.create(installerUrl))
                .header("User-Agent", "PhantomControl-Desktop/$currentVersion")
                .timeout(Duration.ofMinutes(5))
                .GET()
                .build()
            val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofInputStream())
            if (resp.statusCode() !in 200..299) {
                return DesktopUpdateInstallResult.Failed("HTTP ${resp.statusCode()}")
            }
            val totalBytes = resp.headers().firstValueAsLong("Content-Length").orElse(-1L)
            var downloaded = 0L
            resp.body().use { input ->
                targetFile.outputStream().use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        if (totalBytes > 0) {
                            onProgress((downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            onProgress(1f)

            val actualHex = ReleaseUpdateUtils.computeSha256(targetFile)
            if (!actualHex.equals(expectedHex, ignoreCase = true)) {
                runCatching { targetFile.delete() }
                return DesktopUpdateInstallResult.ChecksumMismatch(expected = expectedHex, actual = actualHex)
            }

            ProcessBuilder(targetFile.absolutePath, "/CLOSEAPPLICATIONS")
                .directory(updateDir)
                .start()
            return DesktopUpdateInstallResult.LaunchedInstaller(targetFile)
        } catch (e: Exception) {
            runCatching { targetFile.delete() }
            return DesktopUpdateInstallResult.Failed(e.message ?: e::class.simpleName.orEmpty())
        }
    }

    companion object {
        const val REPO_SLUG: String = "eric11yothelast-Hwanshen/PhantomControl"
        const val REPO_URL: String = "https://github.com/eric11yothelast-Hwanshen/PhantomControl"
        const val CURRENT_DESKTOP_VERSION: String = "0.1.1"
    }
}
