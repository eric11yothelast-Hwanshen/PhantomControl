package pc.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 統一的連線重連監控器（Watchdog）：
 * - 管理指數退避排程（1s → 2s → 4s → 8s → 16s → 30s 上限），連線成功後重置。
 * - 支援外部網路恢復通知（[notifyNetworkRestored]），可立即喚醒退避等待以加速重連。
 */
class ConnectionWatchdog(
    private val initialDelayMs: Long = 1_000L,
    private val maxDelayMs: Long = 30_000L,
    private val delayFn: (suspend (Long) -> Unit)? = null,
) {
    private var attempt: Int = 0

    @Volatile
    private var wakeSignal: CompletableDeferred<Unit>? = null

    /** 取得下一次退避延遲（毫秒）並遞增重試計數 */
    @Synchronized
    fun nextDelayMs(): Long {
        val shift = attempt.coerceAtMost(10)
        val delayMs = (initialDelayMs shl shift).coerceAtMost(maxDelayMs)
        attempt += 1
        return delayMs
    }

    /** 目前累積重試次數 */
    @Synchronized
    fun currentAttempt(): Int = attempt

    /** 連線握手成功後重置退避計數 */
    @Synchronized
    fun reset() {
        attempt = 0
    }

    /**
     * 通知網路已恢復（例如 Wi-Fi 重新連上），立即中斷退避等待並進入下一次重連嘗試。
     */
    fun notifyNetworkRestored() {
        wakeSignal?.complete(Unit)
    }

    /**
     * 持續執行 [sessionRunner]，斷線或例外時自動依指數退避重連。
     */
    suspend fun runForever(
        onScheduleRetry: (attempt: Int, delayMs: Long, reason: String?) -> Unit,
        sessionRunner: suspend () -> String?,
    ) {
        while (true) {
            val reason = try {
                sessionRunner()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "連線例外：${e.message ?: e::class.simpleName}"
            }

            val delayMs = nextDelayMs()
            val currentAttempt = currentAttempt()
            onScheduleRetry(currentAttempt, delayMs, reason)
            awaitBackoffOrNetworkRestore(delayMs)
        }
    }

    private suspend fun awaitBackoffOrNetworkRestore(delayMs: Long) {
        val customDelay = delayFn
        if (customDelay != null) {
            customDelay(delayMs)
            return
        }
        val signal = CompletableDeferred<Unit>()
        wakeSignal = signal
        try {
            withTimeoutOrNull(delayMs) {
                signal.await()
            }
        } finally {
            if (wakeSignal === signal) {
                wakeSignal = null
            }
        }
    }
}
