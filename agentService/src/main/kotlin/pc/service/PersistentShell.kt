package pc.service

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Sentinel 串流讀取與截斷結果（供單元測試與 [PersistentShell] 共用）。
 */
data class SentinelReadResult(
    val exitCode: Int,
    val output: String,
    val truncated: Boolean,
)

/**
 * 常駐 Shell 進程封裝：
 * - 全程維持單一 `/system/bin/sh` 進程，以互斥鎖序列化每次 [exec]。
 * - 每個指令寫入唯一 sentinel，讀到 sentinel 行即結算 exitCode 與輸出。
 * - stdout 上限為 512KB，超過時截斷並於 stderr 附註說明。
 * - 逾時時立即強制結束進程並回收資源（避免殭屍進程），下次呼叫自動重建。
 */
class PersistentShell(
    private val shellBinary: String = DEFAULT_SHELL_BINARY,
    private val maxStdoutBytes: Int = MAX_STDOUT_BYTES,
) : Closeable {

    private val lock = ReentrantLock()
    private val ioExecutor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "pc-shell-io").apply { isDaemon = true }
    }

    private var process: Process? = null
    private var stdinWriter: BufferedWriter? = null
    private var stdoutReader: BufferedReader? = null
    private var stderrReader: BufferedReader? = null

    /**
     * 在常駐 shell 中執行指定指令。
     */
    fun exec(command: String, timeoutMs: Int): ShellResult = lock.withLock {
        val effectiveTimeoutMs = timeoutMs.coerceAtLeast(1)
        ensureProcessLocked()

        val sentinel = UUID.randomUUID().toString().replace("-", "")
        val writer = stdinWriter ?: return ShellResult(
            exitCode = -1,
            stdout = "",
            stderr = "常駐 shell 尚未就緒",
            timedOut = false,
        )
        val outReader = stdoutReader ?: return ShellResult(
            exitCode = -1,
            stdout = "",
            stderr = "常駐 shell stdout 未就緒",
            timedOut = false,
        )
        val errReader = stderrReader ?: return ShellResult(
            exitCode = -1,
            stdout = "",
            stderr = "常駐 shell stderr 未就緒",
            timedOut = false,
        )

        val wrappedScript = buildCommandScript(command, sentinel)
        try {
            writer.write(wrappedScript)
            writer.flush()
        } catch (e: Exception) {
            destroyProcessLocked()
            return ShellResult(
                exitCode = -1,
                stdout = "",
                stderr = "寫入 shell 指令失敗：${e.message}",
                timedOut = false,
            )
        }

        val stdoutFuture = ioExecutor.submit(Callable {
            readUntilSentinel(outReader, sentinel, maxStdoutBytes)
        })
        val stderrFuture = ioExecutor.submit(Callable {
            readStderrUntilSentinel(errReader, sentinel)
        })

        return try {
            val outResult = stdoutFuture.get(effectiveTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            val errOutput = try {
                stderrFuture.get(STDERR_GRACE_MS, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                stderrFuture.cancel(true)
                ""
            }

            val finalStderr = buildString {
                append(errOutput)
                if (outResult.truncated) {
                    if (isNotEmpty() && !endsWith('\n')) append('\n')
                    append(TRUNCATION_NOTICE)
                }
            }

            ShellResult(
                exitCode = outResult.exitCode,
                stdout = outResult.output,
                stderr = finalStderr,
                timedOut = false,
            )
        } catch (_: TimeoutException) {
            stdoutFuture.cancel(true)
            stderrFuture.cancel(true)
            destroyProcessLocked()
            ShellResult(
                exitCode = -1,
                stdout = "",
                stderr = "指令執行逾時（超過 ${effectiveTimeoutMs}ms）",
                timedOut = true,
            )
        } catch (e: Exception) {
            stdoutFuture.cancel(true)
            stderrFuture.cancel(true)
            destroyProcessLocked()
            ShellResult(
                exitCode = -1,
                stdout = "",
                stderr = "讀取 shell 輸出失敗：${e.message}",
                timedOut = false,
            )
        }
    }

    override fun close() {
        lock.withLock {
            destroyProcessLocked()
            ioExecutor.shutdownNow()
        }
    }

    private fun ensureProcessLocked() {
        val current = process
        if (current != null && current.isAlive) {
            return
        }
        destroyProcessLocked()

        val started = ProcessBuilder(shellBinary).start()
        process = started
        stdinWriter = BufferedWriter(OutputStreamWriter(started.outputStream, StandardCharsets.UTF_8))
        stdoutReader = BufferedReader(InputStreamReader(started.inputStream, StandardCharsets.UTF_8))
        stderrReader = BufferedReader(InputStreamReader(started.errorStream, StandardCharsets.UTF_8))
    }

    private fun destroyProcessLocked() {
        runCatching { stdinWriter?.close() }
        runCatching { stdoutReader?.close() }
        runCatching { stderrReader?.close() }
        process?.let { proc ->
            proc.destroyForcibly()
            runCatching { proc.waitFor(PROCESS_REAP_MS, TimeUnit.MILLISECONDS) }
        }
        process = null
        stdinWriter = null
        stdoutReader = null
        stderrReader = null
    }

    companion object {
        const val DEFAULT_SHELL_BINARY: String = "/system/bin/sh"
        const val MAX_STDOUT_BYTES: Int = 512 * 1024
        const val SENTINEL_PREFIX: String = "__PC_DONE_"
        const val STDERR_SENTINEL_PREFIX: String = "__PC_ERR_DONE_"
        const val TRUNCATION_NOTICE: String = "[PhantomControl] stdout 超過 512KB 上限，已截斷"

        private const val STDERR_GRACE_MS: Long = 1_000L
        private const val PROCESS_REAP_MS: Long = 2_000L

        /**
         * 產生附帶 stdout/stderr sentinel 的可執行腳本。
         */
        fun buildCommandScript(command: String, sentinel: String): String = buildString {
            append(command)
            if (!command.endsWith('\n')) {
                append('\n')
            }
            append("__pc_rc=\$?\n")
            append("echo \"${SENTINEL_PREFIX}\${__pc_rc}_${sentinel}\"\n")
            append("echo \"${STDERR_SENTINEL_PREFIX}${sentinel}\" >&2\n")
        }

        /**
         * 解析 sentinel 行，回傳 exitCode；若非對應 sentinel 則回傳 null。
         */
        fun parseSentinelLine(line: String, sentinel: String): Int? {
            if (!line.startsWith(SENTINEL_PREFIX)) return null
            val suffix = "_$sentinel"
            if (!line.endsWith(suffix)) return null
            val codeText = line.substring(SENTINEL_PREFIX.length, line.length - suffix.length)
            return codeText.toIntOrNull()
        }

        /**
         * 從指定 [InputStream] 讀取輸出直到遇到對應 sentinel 行，並於超過 [maxBytes] 時截斷。
         */
        fun readUntilSentinel(
            input: InputStream,
            sentinel: String,
            maxBytes: Int = MAX_STDOUT_BYTES,
        ): SentinelReadResult = readUntilSentinel(
            reader = BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)),
            sentinel = sentinel,
            maxBytes = maxBytes,
        )

        /**
         * 從指定 [BufferedReader] 讀取輸出直到遇到對應 sentinel 行，並於超過 [maxBytes] 時截斷。
         */
        fun readUntilSentinel(
            reader: BufferedReader,
            sentinel: String,
            maxBytes: Int = MAX_STDOUT_BYTES,
        ): SentinelReadResult {
            val builder = StringBuilder()
            var byteCount = 0
            var truncated = false

            while (true) {
                val line = reader.readLine()
                    ?: throw IllegalStateException("shell 串流在遇到 sentinel 前意外關閉")

                val parsedCode = parseSentinelLine(line, sentinel)
                if (parsedCode != null) {
                    return SentinelReadResult(
                        exitCode = parsedCode,
                        output = builder.toString(),
                        truncated = truncated,
                    )
                }

                if (!truncated) {
                    val lineWithNewline = "$line\n"
                    val lineBytes = lineWithNewline.toByteArray(StandardCharsets.UTF_8)
                    val remaining = maxBytes - byteCount
                    if (lineBytes.size <= remaining) {
                        builder.append(lineWithNewline)
                        byteCount += lineBytes.size
                    } else {
                        if (remaining > 0) {
                            val partial = String(lineBytes, 0, remaining, StandardCharsets.UTF_8)
                            builder.append(partial)
                            byteCount = maxBytes
                        }
                        truncated = true
                    }
                }
            }
        }

        internal fun readStderrUntilSentinel(
            reader: BufferedReader,
            sentinel: String,
        ): String {
            val marker = "${STDERR_SENTINEL_PREFIX}${sentinel}"
            val builder = StringBuilder()
            while (true) {
                val line = reader.readLine() ?: break
                if (line == marker) {
                    break
                }
                builder.append(line).append('\n')
            }
            return builder.toString()
        }
    }
}
