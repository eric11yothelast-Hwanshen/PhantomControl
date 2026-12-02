package pc.core

import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import pc.shared.protocol.ApkInstallArgs
import pc.shared.protocol.ApkInstallResult
import pc.shared.protocol.AppClearCacheResult
import pc.shared.protocol.CmdChunk
import pc.shared.protocol.CmdChunkEnd
import pc.shared.protocol.CmdErrorDetail
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.DisplaySetArgs
import pc.shared.protocol.DisplaySetResult
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/**
 * APK 上傳分塊進度。
 */
data class ApkUploadProgress(
    val streamId: String,
    val sentChunks: Int,
    val totalChunks: Int,
    val totalBytes: Long,
    val phase: String,
)

/**
 * APK 分塊上傳與靜默安裝工作階段：
 * - 以 256KB 原始資料為單位 base64 編碼（`seq` 從 0 遞增）送出 `cmd.chunk`
 * - 最後送出 `cmd.chunkEnd`（攜帶整體 SHA-256 校驗碼與 `totalBytes`）
 * - 再派發 `apk.install { streamId, fileName }` 命令並回傳安裝結果。
 */
class ApkUploadSession(
    private val deviceManager: DeviceManager,
    private val commandRouter: CommandRouter,
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    suspend fun uploadAndInstall(
        deviceId: String,
        apkFile: File,
        grantPermissions: Boolean = true,
        installTimeoutMs: Int = DEFAULT_INSTALL_TIMEOUT_MS,
        onProgress: (ApkUploadProgress) -> Unit = {},
    ): Pair<CmdResult, ApkInstallResult?> {
        if (!apkFile.isFile || !apkFile.canRead()) {
            val err = CmdResult(
                msgId = idGenerator(),
                replyTo = "local",
                deviceId = deviceId,
                ts = clockMs(),
                cmd = CommandRegistry.APK_INSTALL,
                ok = false,
                error = CmdErrorDetail(ErrorCodes.PROTOCOL_VIOLATION, "找不到或無法讀取 APK 檔案：${apkFile.absolutePath}"),
            )
            return err to null
        }

        val session = deviceManager.getSession(deviceId)
        if (session == null || session.status != DeviceStatus.ONLINE) {
            val err = CmdResult(
                msgId = idGenerator(),
                replyTo = "local",
                deviceId = deviceId,
                ts = clockMs(),
                cmd = CommandRegistry.APK_INSTALL,
                ok = false,
                error = CmdErrorDetail(ErrorCodes.CAPABILITY_MISSING, "裝置離線或未連線：$deviceId"),
            )
            return err to null
        }

        val totalBytes = apkFile.length()
        val totalChunks = ((totalBytes + chunkSizeBytes - 1) / chunkSizeBytes).toInt().coerceAtLeast(1)
        val streamId = "apk-${idGenerator()}"
        val digest = MessageDigest.getInstance("SHA-256")
        val encoder = Base64.getEncoder()

        var seq = 0
        val buffer = ByteArray(chunkSizeBytes)
        FileInputStream(apkFile).use { fis ->
            while (true) {
                val read = fis.read(buffer)
                if (read <= 0) break
                val slice = if (read == buffer.size) buffer else buffer.copyOf(read)
                digest.update(slice)
                val chunk = CmdChunk(
                    msgId = idGenerator(),
                    deviceId = deviceId,
                    ts = clockMs(),
                    streamId = streamId,
                    seq = seq,
                    b64 = encoder.encodeToString(slice),
                    totalBytes = totalBytes,
                )
                session.sendText(EnvelopeCodec.encode(chunk))
                seq++
                onProgress(
                    ApkUploadProgress(
                        streamId = streamId,
                        sentChunks = seq,
                        totalChunks = totalChunks,
                        totalBytes = totalBytes,
                        phase = "傳輸中 ($seq/$totalChunks)",
                    ),
                )
            }
        }

        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        val endFrame = CmdChunkEnd(
            msgId = idGenerator(),
            deviceId = deviceId,
            ts = clockMs(),
            streamId = streamId,
            seq = seq,
            b64 = "",
            totalBytes = totalBytes,
            checksum = sha256,
        )
        session.sendText(EnvelopeCodec.encode(endFrame))

        onProgress(
            ApkUploadProgress(
                streamId = streamId,
                sentChunks = totalChunks,
                totalChunks = totalChunks,
                totalBytes = totalBytes,
                phase = "校驗並安裝中…",
            ),
        )

        val args = EnvelopeCodec.json.encodeToJsonElement(
            ApkInstallArgs(streamId = streamId, fileName = apkFile.name, grantPermissions = grantPermissions),
        ).jsonObject
        val result = commandRouter.dispatch(
            deviceId = deviceId,
            cmd = CommandRegistry.APK_INSTALL,
            args = args,
            timeoutMs = installTimeoutMs,
        )
        val parsed = result.data?.let {
            runCatching { EnvelopeCodec.json.decodeFromJsonElement<ApkInstallResult>(it) }.getOrNull()
        }
        return result to parsed
    }

    suspend fun clearCache(deviceId: String): Pair<CmdResult, AppClearCacheResult?> {
        val result = commandRouter.dispatch(deviceId = deviceId, cmd = CommandRegistry.APP_CLEAR_CACHE)
        val parsed = result.data?.let {
            runCatching { EnvelopeCodec.json.decodeFromJsonElement<AppClearCacheResult>(it) }.getOrNull()
        }
        return result to parsed
    }

    suspend fun setDisplay(deviceId: String, args: DisplaySetArgs): Pair<CmdResult, DisplaySetResult?> {
        val encoded = EnvelopeCodec.json.encodeToJsonElement(args).jsonObject
        val result = commandRouter.dispatch(
            deviceId = deviceId,
            cmd = CommandRegistry.DISPLAY_SET,
            args = encoded,
        )
        val parsed = result.data?.let {
            runCatching { EnvelopeCodec.json.decodeFromJsonElement<DisplaySetResult>(it) }.getOrNull()
        }
        return result to parsed
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE_BYTES: Int = 256 * 1024
        const val DEFAULT_INSTALL_TIMEOUT_MS: Int = 120_000
    }
}
