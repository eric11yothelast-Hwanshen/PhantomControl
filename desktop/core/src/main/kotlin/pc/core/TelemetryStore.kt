package pc.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import pc.shared.protocol.BatteryTelemetry
import pc.shared.protocol.CpuCoreTelemetry
import pc.shared.protocol.GpuTelemetry
import pc.shared.protocol.MemoryTelemetry
import pc.shared.protocol.NetworkTelemetry
import pc.shared.protocol.TelemetryFrame
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * 固定容量 O(1) 環形緩衝區：溢位時自動覆寫最舊元素，讀取時依時間先後順序回傳。
 */
class RingBuffer<T>(val capacity: Int) {
    init {
        require(capacity > 0) { "RingBuffer capacity 必須大於 0" }
    }

    @Suppress("UNCHECKED_CAST")
    private val items: Array<Any?> = arrayOfNulls(capacity)
    private var head: Int = 0
    private var count: Int = 0

    val size: Int get() = count

    fun add(item: T) {
        if (count < capacity) {
            items[(head + count) % capacity] = item
            count++
        } else {
            items[head] = item
            head = (head + 1) % capacity
        }
    }

    fun replaceLast(item: T) {
        if (count == 0) {
            add(item)
            return
        }
        val lastIdx = (head + count - 1) % capacity
        items[lastIdx] = item
    }

    @Suppress("UNCHECKED_CAST")
    fun lastOrNull(): T? {
        if (count == 0) return null
        val lastIdx = (head + count - 1) % capacity
        return items[lastIdx] as T
    }

    @Suppress("UNCHECKED_CAST")
    fun toList(): List<T> {
        if (count == 0) return emptyList()
        val result = ArrayList<T>(count)
        for (i in 0 until count) {
            result.add(items[(head + i) % capacity] as T)
        }
        return result
    }

    fun clear() {
        items.fill(null)
        head = 0
        count = 0
    }
}

/**
 * 單一裝置的雙環形緩衝遙測歷史快照（供 GUI 戰情室與 MCP 查詢使用）。
 */
data class DeviceTelemetryHistory(
    val deviceId: String,
    /** 即時窗：最近 60 幀（1 秒解析） */
    val realtimeFrames: List<TelemetryFrame>,
    /** 趨勢窗：5 秒分桶，最近 60 點（5 分鐘） */
    val trendFrames: List<TelemetryFrame>,
    /** 最後一次收到的遙測幀（裝置離線時仍保留） */
    val latest: TelemetryFrame?,
)

/**
 * 多裝置遙測儲存庫：
 * - 每台裝置維護雙環形緩衝：即時窗（60 幀、1s 解析）＋趨勢窗（60 點、5s 分桶 = 5 分鐘）。
 * - 寫入複雜度 O(1)，裝置離線時保留最後快照不清除。
 */
class TelemetryStore(
    realtimeCapacity: Int = REALTIME_CAPACITY,
    trendCapacity: Int = TREND_CAPACITY,
    private val trendBucketMs: Long = TREND_BUCKET_MS,
) {
    @Volatile
    private var maxRealtimeCapacity: Int = realtimeCapacity.coerceIn(1, MAX_POINTS_PER_DEVICE)

    @Volatile
    private var maxTrendCapacity: Int = trendCapacity.coerceIn(1, MAX_POINTS_PER_DEVICE)

    val currentRealtimeCapacity: Int get() = maxRealtimeCapacity

    private class DeviceBuffers(
        var realtime: RingBuffer<TelemetryFrame>,
        var trend: RingBuffer<TelemetryFrame>,
    ) {
        var currentBucketIndex: Long = Long.MIN_VALUE
        var bucketCount: Int = 0
        var latest: TelemetryFrame? = null
    }

    private val perDevice = ConcurrentHashMap<String, DeviceBuffers>()
    private val _histories = MutableStateFlow<Map<String, DeviceTelemetryHistory>>(emptyMap())
    val histories: StateFlow<Map<String, DeviceTelemetryHistory>> = _histories.asStateFlow()

    /**
     * 動態調整每裝置保留點數上限（1..[MAX_POINTS_PER_DEVICE]），立即套用於既有與後續資料。
     */
    fun updateMaxPoints(maxPoints: Int) {
        val clamped = maxPoints.coerceIn(1, MAX_POINTS_PER_DEVICE)
        maxRealtimeCapacity = clamped
        maxTrendCapacity = clamped
        for ((deviceId, buffers) in perDevice) {
            synchronized(buffers) {
                val oldRealtime = buffers.realtime.toList().takeLast(clamped)
                val newRealtime = RingBuffer<TelemetryFrame>(clamped)
                oldRealtime.forEach { newRealtime.add(it) }
                buffers.realtime = newRealtime

                val oldTrend = buffers.trend.toList().takeLast(clamped)
                val newTrend = RingBuffer<TelemetryFrame>(clamped)
                oldTrend.forEach { newTrend.add(it) }
                buffers.trend = newTrend
            }
            publish(deviceId, buffers)
        }
    }

    /**
     * 寫入一幀遙測資料（O(1) 寫入雙環形緩衝）並更新 StateFlow。
     */
    fun record(frame: TelemetryFrame) {
        val buffers = perDevice.computeIfAbsent(frame.deviceId) {
            DeviceBuffers(
                realtime = RingBuffer(maxRealtimeCapacity),
                trend = RingBuffer(maxTrendCapacity),
            )
        }
        synchronized(buffers) {
            buffers.realtime.add(frame)
            buffers.latest = frame

            val bucketIndex = frame.ts / trendBucketMs
            if (bucketIndex == buffers.currentBucketIndex && buffers.bucketCount > 0) {
                val existing = buffers.trend.lastOrNull()
                if (existing != null) {
                    val merged = mergeBucketFrame(existing, frame, buffers.bucketCount)
                    buffers.trend.replaceLast(merged)
                    buffers.bucketCount++
                } else {
                    buffers.trend.add(frame)
                    buffers.bucketCount = 1
                }
            } else {
                buffers.currentBucketIndex = bucketIndex
                buffers.bucketCount = 1
                buffers.trend.add(frame)
            }
        }
        publish(frame.deviceId, buffers)
    }

    fun getHistory(deviceId: String): DeviceTelemetryHistory? = _histories.value[deviceId]

    fun getLatest(deviceId: String): TelemetryFrame? = _histories.value[deviceId]?.latest

    fun clear() {
        perDevice.clear()
        _histories.value = emptyMap()
    }

    private fun publish(deviceId: String, buffers: DeviceBuffers) {
        val snapshot = synchronized(buffers) {
            DeviceTelemetryHistory(
                deviceId = deviceId,
                realtimeFrames = buffers.realtime.toList(),
                trendFrames = buffers.trend.toList(),
                latest = buffers.latest,
            )
        }
        val next = LinkedHashMap(_histories.value)
        next[deviceId] = snapshot
        _histories.value = next
    }

    private fun mergeBucketFrame(
        avgSoFar: TelemetryFrame,
        incoming: TelemetryFrame,
        previousCount: Int,
    ): TelemetryFrame {
        val totalCount = previousCount + 1
        fun avgInt(old: Int?, cur: Int?): Int? {
            if (old == null) return cur
            if (cur == null) return old
            return ((old.toLong() * previousCount + cur.toLong()).toDouble() / totalCount).roundToInt()
        }
        fun avgDouble(old: Double?, cur: Double?): Double? {
            if (old == null) return cur
            if (cur == null) return old
            val v = (old * previousCount + cur) / totalCount
            return (v * 10.0).roundToInt() / 10.0
        }

        val oldByCore = avgSoFar.cpu.associateBy { it.core }
        val mergedCpu = incoming.cpu.map { cur ->
            val old = oldByCore[cur.core]
            CpuCoreTelemetry(
                core = cur.core,
                freqKHz = avgInt(old?.freqKHz, cur.freqKHz) ?: cur.freqKHz,
                minFreqKHz = cur.minFreqKHz ?: old?.minFreqKHz,
                maxFreqKHz = cur.maxFreqKHz ?: old?.maxFreqKHz,
                loadPct = avgDouble(old?.loadPct, cur.loadPct),
            )
        }

        val mergedGpu = if (avgSoFar.gpu == null && incoming.gpu == null) {
            null
        } else {
            GpuTelemetry(
                freqKHz = avgInt(avgSoFar.gpu?.freqKHz, incoming.gpu?.freqKHz),
                loadPct = avgDouble(avgSoFar.gpu?.loadPct, incoming.gpu?.loadPct),
            )
        }

        val mergedBattery = BatteryTelemetry(
            tempDeciC = avgInt(avgSoFar.battery.tempDeciC, incoming.battery.tempDeciC),
            currentMa = avgInt(avgSoFar.battery.currentMa, incoming.battery.currentMa),
            voltageMv = avgInt(avgSoFar.battery.voltageMv, incoming.battery.voltageMv),
            levelPct = incoming.battery.levelPct ?: avgSoFar.battery.levelPct,
            charging = incoming.battery.charging ?: avgSoFar.battery.charging,
        )

        val mergedMem = MemoryTelemetry(
            totalMb = incoming.mem.totalMb ?: avgSoFar.mem.totalMb,
            usedMb = avgInt(avgSoFar.mem.usedMb, incoming.mem.usedMb),
            availableMb = avgInt(avgSoFar.mem.availableMb, incoming.mem.availableMb),
        )

        val mergedNet = NetworkTelemetry(
            type = incoming.net.type ?: avgSoFar.net.type,
            cellularGen = incoming.net.cellularGen ?: avgSoFar.net.cellularGen,
            rxKbps = avgDouble(avgSoFar.net.rxKbps, incoming.net.rxKbps),
            txKbps = avgDouble(avgSoFar.net.txKbps, incoming.net.txKbps),
            latencyMs = avgInt(avgSoFar.net.latencyMs, incoming.net.latencyMs),
        )

        return incoming.copy(
            cpu = mergedCpu,
            gpu = mergedGpu,
            battery = mergedBattery,
            mem = mergedMem,
            net = mergedNet,
        )
    }

    companion object {
        const val REALTIME_CAPACITY: Int = 60
        const val TREND_CAPACITY: Int = 60
        const val MAX_POINTS_PER_DEVICE: Int = 300
        const val TREND_BUCKET_MS: Long = 5_000L
    }
}
