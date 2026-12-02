package pc.core

import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import pc.shared.protocol.AndroidDataPathGuard
import pc.shared.protocol.CmdChunk
import pc.shared.protocol.CmdChunkEnd
import pc.shared.protocol.CmdErrorDetail
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.FilesDeleteArgs
import pc.shared.protocol.FilesDeleteResult
import pc.shared.protocol.FilesGetResult
import pc.shared.protocol.FilesListResult
import pc.shared.protocol.FilesPathArgs
import pc.shared.protocol.FilesPutArgs
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 檔案傳輸進度模型（供 GUI 顯示進度條）。
 */
data class FileTransferProgress(
    val streamId: String,
    val doneChunks: Int,
    val totalChunks: Int,
    val totalBytes: Long,
    val phase: String,
)

/**
 * 單筆下載串流重組結果。
 */
data class DownloadAssemblyResult(
    val streamId: String,
    val ready: Boolean,
    val bytes: ByteArray? = null,
    val sha256: String? = null,
    val errorMessage: String? = null,
)

/**
 * 桌面端下載分塊重組器（鏡像 androidAgent 的 `StreamAssembler`，方向為 agent → server）：
 * 支援亂序抵達的 `cmd.chunk`（依 `seq` 排序重組）並於 `cmd.chunkEnd` 校驗整體 SHA-256。
 */
class FileDownloadAssembler {
    private class PendingDownload {
        val chunks = ConcurrentHashMap<Int, ByteArray>()
    }

    private val pending = ConcurrentHashMap<String, PendingDownload>()
    private val completed = ConcurrentHashMap<String, DownloadAssemblyResult>()
    private val decoder = Base64.getDecoder()

    fun onChunk(chunk: CmdChunk) {
        val state = pending.computeIfAbsent(chunk.streamId) { PendingDownload() }
        val bytes = runCatching { decoder.decode(chunk.b64) }.getOrNull() ?: return
        state.chunks[chunk.seq] = bytes
    }

    fun onChunkEnd(end: CmdChunkEnd): DownloadAssemblyResult {
        val state = pending.remove(end.streamId) ?: PendingDownload()
        if (end.b64.isNotEmpty()) {
            val tail = runCatching { decoder.decode(end.b64) }.getOrNull()
            if (tail != null) {
                state.chunks[end.seq] = tail
            }
        }

        val sortedSeqs = state.chunks.keys.sorted()
        val expectedCount = if (end.totalBytes == 0L) 0 else sortedSeqs.size
        if (expectedCount > 0 && sortedSeqs != (0 until expectedCount).toList()) {
            val res = DownloadAssemblyResult(
                streamId = end.streamId,
                ready = false,
                errorMessage = "下載分塊序號不連續：實際 $sortedSeqs",
            )
            completed[end.streamId] = res
            return res
        }

        val out = ByteArrayOutputStream()
        val digest = MessageDigest.getInstance("SHA-256")
        for (seq in sortedSeqs) {
            val part = state.chunks[seq]!!
            out.write(part)
            digest.update(part)
        }
        val assembled = out.toByteArray()
        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }

        if (end.totalBytes != null && assembled.size.toLong() != end.totalBytes) {
            val res = DownloadAssemblyResult(
                streamId = end.streamId,
                ready = false,
                sha256 = actualSha,
                errorMessage = "檔案大小不符：預期 ${end.totalBytes}，實際 ${assembled.size}",
            )
            completed[end.streamId] = res
            return res
        }

        if (!actualSha.equals(end.checksum, ignoreCase = true)) {
            val res = DownloadAssemblyResult(
                streamId = end.streamId,
                ready = false,
                sha256 = actualSha,
                errorMessage = "SHA-256 校驗失敗：預期 ${end.checksum}，實際 $actualSha",
            )
            completed[end.streamId] = res
            return res
        }

        val res = DownloadAssemblyResult(
            streamId = end.streamId,
            ready = true,
            bytes = assembled,
            sha256 = actualSha,
        )
        completed[end.streamId] = res
        return res
    }

    fun consumeResult(streamId: String): DownloadAssemblyResult? = completed.remove(streamId)
}

/**
 * 通用分塊檔案上傳器（一般化自 `ApkUploadSession`，256KB 分塊 + SHA-256）。
 */
class ChunkedFileUploadSession(
    private val deviceManager: DeviceManager,
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    data class UploadedStream(
        val streamId: String,
        val totalBytes: Long,
        val sha256: String,
    )

    suspend fun sendFile(
        deviceId: String,
        localFile: File,
        streamPrefix: String = "file",
        onProgress: (FileTransferProgress) -> Unit = {},
    ): Result<UploadedStream> {
        if (!localFile.isFile || !localFile.canRead()) {
            return Result.failure(IllegalArgumentException("找不到或無法讀取本機檔案：${localFile.absolutePath}"))
        }
        val session = deviceManager.getSession(deviceId)
        if (session == null || session.status != DeviceStatus.ONLINE) {
            return Result.failure(IllegalStateException("裝置離線或未連線：$deviceId"))
        }

        val totalBytes = localFile.length()
        val totalChunks = ((totalBytes + chunkSizeBytes - 1) / chunkSizeBytes).toInt().coerceAtLeast(1)
        val streamId = "$streamPrefix-${idGenerator()}"
        val digest = MessageDigest.getInstance("SHA-256")
        val encoder = Base64.getEncoder()

        var seq = 0
        val buffer = ByteArray(chunkSizeBytes)
        FileInputStream(localFile).use { fis ->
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
                    FileTransferProgress(
                        streamId = streamId,
                        doneChunks = seq,
                        totalChunks = totalChunks,
                        totalBytes = totalBytes,
                        phase = "上傳中 ($seq/$totalChunks)",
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
        return Result.success(UploadedStream(streamId = streamId, totalBytes = totalBytes, sha256 = sha256))
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE_BYTES: Int = 256 * 1024
    }
}

/**
 * `/sdcard/Android/{data,obb}` 檔案管理核心服務（桌面端縱深防禦：派發前先以 [AndroidDataPathGuard] 驗路徑）。
 */
class FileTransferService(
    private val deviceManager: DeviceManager,
    private val commandRouter: CommandRouter,
    val downloadAssembler: FileDownloadAssembler = FileDownloadAssembler(),
    private val uploader: ChunkedFileUploadSession = ChunkedFileUploadSession(deviceManager),
    private val logger: (String) -> Unit = { System.err.println("[FileTransferService] $it") },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    suspend fun list(deviceId: String, path: String): Pair<CmdResult, FilesListResult?> {
        val guard = AndroidDataPathGuard.validate(path)
        if (!guard.allowed || guard.normalizedPath == null) {
            logger("桌面端拒絕越界路徑 files.list：$path（${guard.reason}）")
            return localError(deviceId, CommandRegistry.FILES_LIST, guard.reason ?: "路徑不允許") to null
        }
        val args = EnvelopeCodec.json.encodeToJsonElement(FilesPathArgs(guard.normalizedPath!!)).jsonObject
        val res = commandRouter.dispatch(deviceId, CommandRegistry.FILES_LIST, args)
        val parsed = res.data?.let {
            runCatching { EnvelopeCodec.json.decodeFromJsonElement<FilesListResult>(it) }.getOrNull()
        }
        return res to parsed
    }

    suspend fun download(
        deviceId: String,
        remotePath: String,
        localTargetFile: File,
        timeoutMs: Int = DEFAULT_TRANSFER_TIMEOUT_MS,
    ): Pair<CmdResult, FilesGetResult?> {
        val guard = AndroidDataPathGuard.validate(remotePath, forbidRootItself = true)
        if (!guard.allowed || guard.normalizedPath == null) {
            logger("桌面端拒絕越界路徑 files.get：$remotePath（${guard.reason}）")
            return localError(deviceId, CommandRegistry.FILES_GET, guard.reason ?: "路徑不允許") to null
        }
        val args = EnvelopeCodec.json.encodeToJsonElement(FilesPathArgs(guard.normalizedPath!!)).jsonObject
        val res = commandRouter.dispatch(deviceId, CommandRegistry.FILES_GET, args, timeoutMs = timeoutMs)
        if (!res.ok) return res to null
        val parsed = res.data?.let {
            runCatching { EnvelopeCodec.json.decodeFromJsonElement<FilesGetResult>(it) }.getOrNull()
        } ?: return localError(deviceId, CommandRegistry.FILES_GET, "缺少 files.get 回傳資料") to null

        val assembly = downloadAssembler.consumeResult(parsed.streamId)
        if (assembly == null || !assembly.ready || assembly.bytes == null) {
            return localError(
                deviceId,
                CommandRegistry.FILES_GET,
                assembly?.errorMessage ?: "下載分塊校驗失敗或遺失：${parsed.streamId}",
            ) to null
        }
        localTargetFile.parentFile?.mkdirs()
        FileOutputStream(localTargetFile).use { it.write(assembly.bytes) }
        return res to parsed
    }

    suspend fun upload(
        deviceId: String,
        localFile: File,
        remotePath: String,
        timeoutMs: Int = DEFAULT_TRANSFER_TIMEOUT_MS,
        onProgress: (FileTransferProgress) -> Unit = {},
    ): CmdResult {
        val guard = AndroidDataPathGuard.validate(remotePath, forbidRootItself = true)
        if (!guard.allowed || guard.normalizedPath == null) {
            logger("桌面端拒絕越界路徑 files.put：$remotePath（${guard.reason}）")
            return localError(deviceId, CommandRegistry.FILES_PUT, guard.reason ?: "路徑不允許")
        }
        val uploaded = uploader.sendFile(deviceId, localFile, onProgress = onProgress).getOrElse { e ->
            return localError(deviceId, CommandRegistry.FILES_PUT, e.message ?: "上傳失敗")
        }
        val args = EnvelopeCodec.json.encodeToJsonElement(
            FilesPutArgs(streamId = uploaded.streamId, path = guard.normalizedPath!!),
        ).jsonObject
        return commandRouter.dispatch(deviceId, CommandRegistry.FILES_PUT, args, timeoutMs = timeoutMs)
    }

    suspend fun previewDelete(deviceId: String, remotePath: String): Pair<CmdResult, FilesDeleteResult?> =
        deleteInternal(deviceId, remotePath, confirm = false)

    suspend fun confirmDelete(deviceId: String, remotePath: String): Pair<CmdResult, FilesDeleteResult?> =
        deleteInternal(deviceId, remotePath, confirm = true)

    private suspend fun deleteInternal(
        deviceId: String,
        remotePath: String,
        confirm: Boolean,
    ): Pair<CmdResult, FilesDeleteResult?> {
        val guard = AndroidDataPathGuard.validate(remotePath, forbidRootItself = true)
        if (!guard.allowed || guard.normalizedPath == null) {
            logger("桌面端拒絕越界路徑 files.delete：$remotePath（${guard.reason}）")
            return localError(deviceId, CommandRegistry.FILES_DELETE, guard.reason ?: "路徑不允許") to null
        }
        val args = EnvelopeCodec.json.encodeToJsonElement(
            FilesDeleteArgs(path = guard.normalizedPath!!, confirm = confirm),
        ).jsonObject
        val res = commandRouter.dispatch(deviceId, CommandRegistry.FILES_DELETE, args)
        val parsed = res.data?.let {
            runCatching { EnvelopeCodec.json.decodeFromJsonElement<FilesDeleteResult>(it) }.getOrNull()
        }
        return res to parsed
    }

    private fun localError(deviceId: String, cmd: String, message: String): CmdResult = CmdResult(
        msgId = idGenerator(),
        replyTo = "local",
        deviceId = deviceId,
        ts = clockMs(),
        cmd = cmd,
        ok = false,
        error = CmdErrorDetail(ErrorCodes.PROTOCOL_VIOLATION, message),
    )

    companion object {
        const val DEFAULT_TRANSFER_TIMEOUT_MS: Int = 120_000
    }
}
