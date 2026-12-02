package pc.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pc.shared.protocol.EventLogcat
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue

/**
 * 抽象化獨立 `logcat -v time` 進程介面（便於單元測試注入假進程驗證退訂回收）。
 */
interface ManagedLogcatProcess {
    val inputStream: InputStream
    fun destroy()
}

/**
 * 已解析的單行 Logcat 結構。
 */
data class ParsedLogcatLine(
    val timestamp: String,
    val level: String,
    val tag: String,
    val message: String,
    val rawLine: String,
)

/**
 * `logcat -v time` 行解析與層級過濾純函數工具。
 */
object LogcatLineParser {
    // 範例：12-01 14:30:12.345 E/AndroidRuntime( 1234): FATAL EXCEPTION: main
    private val TIME_FORMAT_REGEX =
        Regex("""^(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3})\s+([VDIWEFA])/([^(\r\n]+?)\(\s*\d+\):\s?(.*)$""")

    private val LEVEL_PRIORITY = mapOf(
        "V" to 0,
        "D" to 1,
        "I" to 2,
        "W" to 3,
        "E" to 4,
        "F" to 5,
        "A" to 6,
    )

    fun parseLine(
        rawLine: String,
        previousLevel: String = "I",
        previousTag: String = "",
    ): ParsedLogcatLine {
        val match = TIME_FORMAT_REGEX.matchEntire(rawLine)
        return if (match != null) {
            ParsedLogcatLine(
                timestamp = match.groupValues[1],
                level = match.groupValues[2].uppercase(),
                tag = match.groupValues[3].trim(),
                message = match.groupValues[4],
                rawLine = rawLine,
            )
        } else {
            // 多行 stacktrace 延續行：繼承前一行 level 與 tag
            ParsedLogcatLine(
                timestamp = "",
                level = previousLevel,
                tag = previousTag,
                message = rawLine,
                rawLine = rawLine,
            )
        }
    }

    fun matchesFilter(
        parsed: ParsedLogcatLine,
        minLevel: String?,
        keyword: String?,
    ): Boolean {
        val minPrio = minLevel?.uppercase()?.let { LEVEL_PRIORITY[it] } ?: 0
        val curPrio = LEVEL_PRIORITY[parsed.level.uppercase()] ?: 0
        if (curPrio < minPrio) return false
        if (!keyword.isNullOrBlank()) {
            val kw = keyword.lowercase()
            if (!parsed.rawLine.lowercase().contains(kw) && !parsed.tag.lowercase().contains(kw)) {
                return false
            }
        }
        return true
    }
}

/**
 * Android 端 Logcat 訂閱管理器：
 * - 每筆訂閱各自啟動獨立 `logcat -v time` 進程（絕不占用 `PersistentShell`）。
 * - 節流機制：每 [throttleWindowMs]（預設 100ms）最多送出 [maxLinesPerBatch]（預設 200）行。
 * - 退訂或裝置離線時立即 kill 進程並清理資源。
 */
class LogcatSessionManager(
    private val sendEvent: suspend (EventLogcat) -> Boolean,
    private val processFactory: () -> ManagedLogcatProcess = { defaultLogcatProcess() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val throttleWindowMs: Long = DEFAULT_THROTTLE_WINDOW_MS,
    private val maxLinesPerBatch: Int = DEFAULT_MAX_LINES_PER_BATCH,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    private class ActiveSubscription(
        val id: String,
        val process: ManagedLogcatProcess,
        val readerThread: Thread,
        val emitterJob: Job,
    )

    private val subscriptions = ConcurrentHashMap<String, ActiveSubscription>()

    val activeCount: Int get() = subscriptions.size

    fun subscribe(
        deviceId: String,
        minLevel: String? = null,
        filter: String? = null,
    ): String {
        val subId = "logcat-${idGenerator()}"
        val proc = processFactory()
        val queue = LinkedBlockingQueue<EventLogcat>(MAX_QUEUE_CAPACITY)

        val readerThread = Thread({
            var lastLevel = "I"
            var lastTag = ""
            try {
                BufferedReader(InputStreamReader(proc.inputStream, StandardCharsets.UTF_8)).use { reader ->
                    while (!Thread.currentThread().isInterrupted) {
                        val line = reader.readLine() ?: break
                        val parsed = LogcatLineParser.parseLine(line, lastLevel, lastTag)
                        if (parsed.timestamp.isNotEmpty()) {
                            lastLevel = parsed.level
                            lastTag = parsed.tag
                        }
                        if (!LogcatLineParser.matchesFilter(parsed, minLevel, filter)) continue
                        val event = EventLogcat(
                            msgId = idGenerator(),
                            deviceId = deviceId,
                            ts = clockMs(),
                            subscriptionId = subId,
                            level = parsed.level,
                            tag = parsed.tag,
                            line = parsed.rawLine,
                        )
                        if (!queue.offer(event)) {
                            queue.poll()
                            queue.offer(event)
                        }
                    }
                }
            } catch (_: Exception) {
                // 進程被退訂關閉時正常結束
            }
        }, "pc-logcat-reader-$subId").apply {
            isDaemon = true
        }

        val emitterJob = scope.launch {
            val batch = ArrayList<EventLogcat>(maxLinesPerBatch)
            while (isActive) {
                batch.clear()
                queue.drainTo(batch, maxLinesPerBatch)
                for (evt in batch) {
                    runCatching { sendEvent(evt) }
                }
                delay(throttleWindowMs)
            }
        }

        subscriptions[subId] = ActiveSubscription(
            id = subId,
            process = proc,
            readerThread = readerThread,
            emitterJob = emitterJob,
        )
        readerThread.start()
        return subId
    }

    fun unsubscribe(subscriptionId: String): Boolean {
        val sub = subscriptions.remove(subscriptionId) ?: return false
        sub.emitterJob.cancel()
        sub.readerThread.interrupt()
        runCatching { sub.process.destroy() }
        return true
    }

    /**
     * 裝置離線時呼叫：關閉全部訂閱並回收進程。
     */
    fun unsubscribeAll() {
        val ids = subscriptions.keys.toList()
        for (id in ids) {
            unsubscribe(id)
        }
    }

    companion object {
        const val DEFAULT_THROTTLE_WINDOW_MS: Long = 100L
        const val DEFAULT_MAX_LINES_PER_BATCH: Int = 200
        private const val MAX_QUEUE_CAPACITY: Int = 4_000

        /**
         * 透過 Shizuku.newProcess 啟動高權限 `logcat -v time` 進程，解決一般 App 無 READ_LOGS 問題。
         */
        internal fun createShizukuLogcatProcess(
            shizukuProcessInvoker: (Array<String>, Array<String>?, String?) -> Process = ::invokeShizukuNewProcess,
        ): ManagedLogcatProcess {
            val process = shizukuProcessInvoker(arrayOf("logcat", "-v", "time"), null, null)
            return object : ManagedLogcatProcess {
                override val inputStream: InputStream = process.inputStream
                override fun destroy() {
                    runCatching { process.destroyForcibly() }
                }
            }
        }

        private fun defaultLogcatProcess(): ManagedLogcatProcess = createShizukuLogcatProcess()

        private fun invokeShizukuNewProcess(
            cmd: Array<String>,
            env: Array<String>?,
            dir: String?,
        ): Process {
            val alive = runCatching { rikka.shizuku.Shizuku.pingBinder() }.getOrDefault(false)
            if (!alive) {
                throw IllegalStateException("Shizuku 未啟動，無法透過 Shizuku.newProcess 讀取系統 Logcat")
            }
            val method = rikka.shizuku.Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            )
            method.isAccessible = true
            return method.invoke(null, cmd, env, dir) as Process
        }
    }
}
