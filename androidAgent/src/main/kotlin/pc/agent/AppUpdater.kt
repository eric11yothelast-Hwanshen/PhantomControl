package pc.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Android 端 GitHub Release 更新候選資料。
 */
data class AndroidReleaseCandidate(
    val tagName: String,
    val version: String,
    val prerelease: Boolean,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkSha256Url: String?,
)

sealed interface AndroidUpdateCheckResult {
    data object UpToDate : AndroidUpdateCheckResult
    data class UpdateAvailable(val release: AndroidReleaseCandidate) : AndroidUpdateCheckResult
    data object SilentSkip : AndroidUpdateCheckResult
    data class Failed(val message: String) : AndroidUpdateCheckResult
}

sealed interface AndroidDownloadResult {
    data class ReadyToInstall(val apkFile: File) : AndroidDownloadResult
    data object ChecksumFailed : AndroidDownloadResult
    data class Failed(val message: String) : AndroidDownloadResult
}

/**
 * Android 端純函數版本比較、通道分流、資產解析與 SHA-256 校驗工具（便於單元測試）。
 */
object AndroidReleaseParser {
    private val HEX_64_PATTERN = Regex("""\b([0-9a-fA-F]{64})\b""")

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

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

    fun extractSha256Hex(raw: String?): String? =
        raw?.let { HEX_64_PATTERN.find(it)?.groupValues?.getOrNull(1)?.lowercase() }

    fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifySha256FailClosed(file: File, expectedText: String?): Boolean {
        val expected = extractSha256Hex(expectedText) ?: return false
        if (!file.isFile) return false
        return computeSha256(file).equals(expected, ignoreCase = true)
    }

    fun parseRelease(rawJson: String, channel: String): AndroidReleaseCandidate? {
        val json = Json { ignoreUnknownKeys = true }
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return null
        val allowPrerelease = channel.equals("beta", ignoreCase = true)

        val entries: List<JsonObject> = when (root) {
            is JsonObject -> listOf(root)
            is JsonArray -> root.mapNotNull { it as? JsonObject }
            else -> emptyList()
        }

        val chosen = entries.firstOrNull { obj ->
            val draft = obj["draft"]?.jsonPrimitive?.booleanOrNull ?: false
            val pre = obj["prerelease"]?.jsonPrimitive?.booleanOrNull ?: false
            !draft && (allowPrerelease || !pre)
        } ?: return null

        val tagName = chosen["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (tagName.isBlank()) return null
        val htmlUrl = chosen["html_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val prerelease = chosen["prerelease"]?.jsonPrimitive?.booleanOrNull ?: false
        val assets = chosen["assets"]?.jsonArray?.mapNotNull { it as? JsonObject }.orEmpty()

        val apkAsset = assets.firstOrNull { asset ->
            asset["name"]?.jsonPrimitive?.contentOrNull.equals("app-release.apk", ignoreCase = true)
        }
        val shaAsset = assets.firstOrNull { asset ->
            asset["name"]?.jsonPrimitive?.contentOrNull.equals("app-release.apk.sha256", ignoreCase = true)
        }

        return AndroidReleaseCandidate(
            tagName = tagName,
            version = normalizeVersion(tagName),
            prerelease = prerelease,
            htmlUrl = htmlUrl,
            apkDownloadUrl = apkAsset?.get("browser_download_url")?.jsonPrimitive?.contentOrNull,
            apkSha256Url = shaAsset?.get("browser_download_url")?.jsonPrimitive?.contentOrNull,
        )
    }
}

/**
 * Android 端程式內更新下載與 FileProvider 安裝助手（零 GMS 依賴、403/429 靜默、無網不報錯）。
 */
class AndroidAppUpdater(
    private val context: Context,
    private val repoSlug: String = REPO_SLUG,
) {
    fun currentVersionName(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }.getOrDefault("0.0.0")

    fun canRequestPackageInstalls(): Boolean = runCatching {
        context.packageManager.canRequestPackageInstalls()
    }.getOrDefault(true)

    fun buildUnknownSourcesSettingsIntent(): Intent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    suspend fun checkForUpdate(channel: String): AndroidUpdateCheckResult = withContext(Dispatchers.IO) {
        val endpoint = if (channel.equals("beta", ignoreCase = true)) {
            "https://api.github.com/repos/$repoSlug/releases?per_page=10"
        } else {
            "https://api.github.com/repos/$repoSlug/releases/latest"
        }
        val conn = runCatching {
            (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "PhantomControl-Android/${currentVersionName()}")
            }
        }.getOrElse {
            return@withContext AndroidUpdateCheckResult.SilentSkip
        }

        try {
            val code = conn.responseCode
            if (code == 403 || code == 429 || code == 404) {
                return@withContext AndroidUpdateCheckResult.SilentSkip
            }
            if (code !in 200..299) {
                return@withContext AndroidUpdateCheckResult.Failed("HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val release = AndroidReleaseParser.parseRelease(body, channel)
                ?: return@withContext AndroidUpdateCheckResult.UpToDate
            if (!AndroidReleaseParser.isNewer(release.version, currentVersionName())) {
                return@withContext AndroidUpdateCheckResult.UpToDate
            }
            AndroidUpdateCheckResult.UpdateAvailable(release)
        } catch (_: Exception) {
            AndroidUpdateCheckResult.SilentSkip
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadApk(
        release: AndroidReleaseCandidate,
        onProgress: (Float) -> Unit = {},
    ): AndroidDownloadResult = withContext(Dispatchers.IO) {
        val apkUrl = release.apkDownloadUrl ?: return@withContext AndroidDownloadResult.Failed("Missing APK asset")
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val targetFile = File(updatesDir, "app-release.apk")

        try {
            val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "PhantomControl-Android/${currentVersionName()}")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    return@withContext AndroidDownloadResult.Failed("HTTP ${conn.responseCode}")
                }
                val total = conn.contentLengthLong
                var downloaded = 0L
                conn.inputStream.use { input ->
                    targetFile.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            downloaded += n
                            if (total > 0L) {
                                onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                onProgress(1f)
            } finally {
                conn.disconnect()
            }

            // 若有 .sha256 資產，強制 fail-closed 校驗
            val shaUrl = release.apkSha256Url
            if (shaUrl != null) {
                val shaText = runCatching {
                    URL(shaUrl).readText()
                }.getOrNull()
                if (!AndroidReleaseParser.verifySha256FailClosed(targetFile, shaText)) {
                    runCatching { targetFile.delete() }
                    return@withContext AndroidDownloadResult.ChecksumFailed
                }
            }
            AndroidDownloadResult.ReadyToInstall(targetFile)
        } catch (e: Exception) {
            runCatching { targetFile.delete() }
            AndroidDownloadResult.Failed(e.message ?: e::class.simpleName.orEmpty())
        }
    }

    fun buildInstallIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    companion object {
        const val REPO_SLUG: String = "eric11yothelast-Hwanshen/PhantomControl"
        const val REPO_URL: String = "https://github.com/eric11yothelast-Hwanshen/PhantomControl"
    }
}
