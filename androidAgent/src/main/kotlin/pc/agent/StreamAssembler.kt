package pc.agent

import pc.shared.protocol.CmdChunk
import pc.shared.protocol.CmdChunkEnd
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * 單一分塊串流的重組驗證結果。
 */
data class StreamAssemblyResult(
    val streamId: String,
    val ready: Boolean,
    val file: File? = null,
    val actualSha256: String? = null,
    val errorMessage: String? = null,
)

/**
 * Android 端分塊串流重組器（`cmd.chunk` / `cmd.chunkEnd`）：
 * - 支援亂序抵達的分塊（依 `seq` 重新排序）。
 * - 收到 `cmd.chunkEnd` 時寫入 `<baseDir>/pc_install/<streamId>.apk` 並進行整體 SHA-256 校驗。
 * - 校驗失敗時立即刪除暫存檔並標記失敗，絕不交付給安裝指令。
 */
class StreamAssembler(
    private val baseDir: File,
) {
    private val pendingChunks = ConcurrentHashMap<String, MutableMap<Int, ByteArray>>()
    private val results = ConcurrentHashMap<String, StreamAssemblyResult>()

    fun onChunk(chunk: CmdChunk) {
        if (!STREAM_ID_REGEX.matches(chunk.streamId)) return
        val bytes = runCatching { Base64.getDecoder().decode(chunk.b64) }.getOrNull() ?: return
        val map = pendingChunks.computeIfAbsent(chunk.streamId) { LinkedHashMap() }
        synchronized(map) {
            map[chunk.seq] = bytes
        }
    }

    fun onChunkEnd(end: CmdChunkEnd): StreamAssemblyResult {
        if (!STREAM_ID_REGEX.matches(end.streamId)) {
            return StreamAssemblyResult(
                streamId = end.streamId,
                ready = false,
                errorMessage = "無效的 streamId：${end.streamId}",
            )
        }

        val map = pendingChunks.remove(end.streamId) ?: LinkedHashMap()
        val orderedEntries = synchronized(map) {
            if (end.b64.isNotEmpty()) {
                val tailBytes = runCatching { Base64.getDecoder().decode(end.b64) }.getOrNull()
                if (tailBytes != null) {
                    map[end.seq] = tailBytes
                }
            }
            map.entries.sortedBy { it.key }
        }

        if (orderedEntries.isEmpty()) {
            val failed = StreamAssemblyResult(
                streamId = end.streamId,
                ready = false,
                errorMessage = "未收到任何分塊資料",
            )
            results[end.streamId] = failed
            return failed
        }

        // 確認 seq 連續（0..size-1）
        for (i in orderedEntries.indices) {
            if (orderedEntries[i].key != i) {
                val failed = StreamAssemblyResult(
                    streamId = end.streamId,
                    ready = false,
                    errorMessage = "分塊序號缺漏：預期 seq=$i，實際 seq=${orderedEntries[i].key}",
                )
                results[end.streamId] = failed
                return failed
            }
        }

        val installDir = File(baseDir, "pc_install")
        installDir.mkdirs()
        val targetFile = File(installDir, "${end.streamId}.apk")

        val digest = MessageDigest.getInstance("SHA-256")
        var totalWritten = 0L
        try {
            FileOutputStream(targetFile).use { fos ->
                for ((_, bytes) in orderedEntries) {
                    fos.write(bytes)
                    digest.update(bytes)
                    totalWritten += bytes.size
                }
                fos.flush()
            }
        } catch (e: Exception) {
            targetFile.delete()
            val failed = StreamAssemblyResult(
                streamId = end.streamId,
                ready = false,
                errorMessage = "寫入暫存檔失敗：${e.message}",
            )
            results[end.streamId] = failed
            return failed
        }

        val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actualSha256.equals(end.checksum.trim(), ignoreCase = true)) {
            targetFile.delete()
            val failed = StreamAssemblyResult(
                streamId = end.streamId,
                ready = false,
                actualSha256 = actualSha256,
                errorMessage = "SHA-256 校驗失敗：預期 ${end.checksum}，實際 $actualSha256",
            )
            results[end.streamId] = failed
            return failed
        }

        if (end.totalBytes != null && end.totalBytes != totalWritten) {
            targetFile.delete()
            val failed = StreamAssemblyResult(
                streamId = end.streamId,
                ready = false,
                actualSha256 = actualSha256,
                errorMessage = "檔案位元組數不符：預期 ${end.totalBytes}，實際 $totalWritten",
            )
            results[end.streamId] = failed
            return failed
        }

        val ready = StreamAssemblyResult(
            streamId = end.streamId,
            ready = true,
            file = targetFile,
            actualSha256 = actualSha256,
        )
        results[end.streamId] = ready
        return ready
    }

    /**
     * 取出已完成校驗的結果（同時從表內移除）；呼叫方負責安裝完成後刪除檔案。
     */
    fun consumeResult(streamId: String): StreamAssemblyResult? = results.remove(streamId)

    companion object {
        private val STREAM_ID_REGEX = Regex("^[a-zA-Z0-9._-]+$")

        /**
         * 解析 `pm install` 輸出（回傳 `ok to sessionOrError`）。
         */
        fun parsePmInstallOutput(stdout: String, stderr: String, exitCode: Int): Pair<Boolean, String> {
            val combined = "$stdout\n$stderr".trim()
            val success = exitCode == 0 && combined.contains("Success", ignoreCase = true)
            val sessionRegex = Regex("""session\s*\[?(\d+)]?""", RegexOption.IGNORE_CASE)
            val sessionId = sessionRegex.find(combined)?.groupValues?.getOrNull(1)
            val label = when {
                success && sessionId != null -> "session-$sessionId"
                success -> "Success"
                else -> combined.lines().firstOrNull { it.contains("Failure", ignoreCase = true) }
                    ?: combined.ifBlank { "exitCode=$exitCode" }
            }
            return success to label
        }

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
    }
}
