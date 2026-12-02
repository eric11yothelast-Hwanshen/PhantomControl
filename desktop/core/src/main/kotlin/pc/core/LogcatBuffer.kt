package pc.core

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.EventLogcat
import pc.shared.protocol.LogcatSubscribeArgs
import pc.shared.protocol.LogcatSubscribeResult
import pc.shared.protocol.LogcatUnsubscribeArgs
import java.util.concurrent.ConcurrentHashMap

/**
 * 桌面端 Logcat 環形緩衝與事件匯流排：
 * - 每筆訂閱維護 5000 行 O(1) 環形緩衝（溢位覆寫最舊行）。
 * - 透過 `events` SharedFlow 與 `logsBySubscription` StateFlow 供 GUI 與 Phase 3 MCP 查詢。
 */
class LogcatBuffer(
    capacityPerSubscription: Int = DEFAULT_CAPACITY,
) {
    @Volatile
    private var maxCapacity: Int = capacityPerSubscription.coerceIn(1, MAX_CAPACITY_LIMIT)

    val currentCapacity: Int get() = maxCapacity

    private val buffers = ConcurrentHashMap<String, RingBuffer<EventLogcat>>()
    private val _events = MutableSharedFlow<EventLogcat>(extraBufferCapacity = 1024)
    val events: SharedFlow<EventLogcat> = _events.asSharedFlow()

    private val _logsBySubscription = MutableStateFlow<Map<String, List<EventLogcat>>>(emptyMap())
    val logsBySubscription: StateFlow<Map<String, List<EventLogcat>>> = _logsBySubscription.asStateFlow()

    /**
     * 動態調整每訂閱緩衝行數上限（供設定頁調整用）。
     */
    fun updateCapacity(newCapacity: Int) {
        val clamped = newCapacity.coerceIn(1, MAX_CAPACITY_LIMIT)
        maxCapacity = clamped
        val next = LinkedHashMap(_logsBySubscription.value)
        for ((subId, ring) in buffers) {
            val retained = synchronized(ring) { ring.toList().takeLast(clamped) }
            val replacement = RingBuffer<EventLogcat>(clamped)
            retained.forEach { replacement.add(it) }
            buffers[subId] = replacement
            next[subId] = retained
        }
        _logsBySubscription.value = next
    }

    fun record(event: EventLogcat) {
        val ring = buffers.computeIfAbsent(event.subscriptionId) {
            RingBuffer(maxCapacity)
        }
        val snapshot = synchronized(ring) {
            ring.add(event)
            ring.toList()
        }
        val next = LinkedHashMap(_logsBySubscription.value)
        next[event.subscriptionId] = snapshot
        _logsBySubscription.value = next
        _events.tryEmit(event)
    }

    /**
     * 過濾查詢介面（供 GUI 與 Phase 3 MCP 工具共用）。
     */
    fun query(
        deviceId: String? = null,
        subscriptionId: String? = null,
        minLevel: String? = null,
        keyword: String? = null,
        limit: Int = 500,
    ): List<EventLogcat> {
        val source = if (subscriptionId != null) {
            _logsBySubscription.value[subscriptionId].orEmpty()
        } else {
            _logsBySubscription.value.values.flatten()
        }
        val minPrio = minLevel?.uppercase()?.let { LEVEL_ORDER[it] } ?: 0
        val kw = keyword?.trim()?.lowercase().orEmpty()

        val filtered = source.filter { evt ->
            if (deviceId != null && evt.deviceId != deviceId) return@filter false
            val prio = LEVEL_ORDER[evt.level.uppercase()] ?: 0
            if (prio < minPrio) return@filter false
            if (kw.isNotEmpty() && !evt.line.lowercase().contains(kw) && !evt.tag.lowercase().contains(kw)) {
                return@filter false
            }
            true
        }
        return if (limit > 0 && filtered.size > limit) filtered.takeLast(limit) else filtered
    }

    fun clear(subscriptionId: String) {
        buffers[subscriptionId]?.let { ring ->
            synchronized(ring) { ring.clear() }
        }
        val next = LinkedHashMap(_logsBySubscription.value)
        next[subscriptionId] = emptyList()
        _logsBySubscription.value = next
    }

    fun removeSubscription(subscriptionId: String) {
        buffers.remove(subscriptionId)
        val next = LinkedHashMap(_logsBySubscription.value)
        next.remove(subscriptionId)
        _logsBySubscription.value = next
    }

    /** 檢查指定裝置目前是否已有快取日誌（供 MCP read_logcat 判斷是否需臨時訂閱） */
    fun hasLogsForDevice(deviceId: String): Boolean =
        _logsBySubscription.value.values.any { list -> list.any { it.deviceId == deviceId } }

    companion object {
        const val DEFAULT_CAPACITY: Int = 2_000
        const val MAX_CAPACITY_LIMIT: Int = 10_000

        private val LEVEL_ORDER = mapOf(
            "V" to 0,
            "D" to 1,
            "I" to 2,
            "W" to 3,
            "E" to 4,
            "F" to 5,
            "A" to 6,
        )
    }
}

/**
 * Logcat 訂閱／退訂核心服務（薄殼呼叫 [CommandRouter] 並管理 [LogcatBuffer]）。
 */
class LogcatService(
    private val commandRouter: CommandRouter,
    val buffer: LogcatBuffer,
) {
    suspend fun subscribe(
        deviceId: String,
        level: String? = null,
        filter: String? = null,
    ): Pair<CmdResult, String?> {
        val args = EnvelopeCodec.json.encodeToJsonElement(
            LogcatSubscribeArgs(level = level, filter = filter),
        ).jsonObject
        val res = commandRouter.dispatch(deviceId, CommandRegistry.LOGCAT_SUBSCRIBE, args)
        val subId = res.data?.let {
            runCatching { EnvelopeCodec.json.decodeFromJsonElement<LogcatSubscribeResult>(it).subscriptionId }.getOrNull()
        }
        return res to subId
    }

    suspend fun unsubscribe(deviceId: String, subscriptionId: String): CmdResult {
        val args = EnvelopeCodec.json.encodeToJsonElement(
            LogcatUnsubscribeArgs(subscriptionId = subscriptionId),
        ).jsonObject
        val res = commandRouter.dispatch(deviceId, CommandRegistry.LOGCAT_UNSUBSCRIBE, args)
        buffer.removeSubscription(subscriptionId)
        return res
    }
}
