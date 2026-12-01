package pc.core

import pc.shared.protocol.BatteryTelemetry
import pc.shared.protocol.CpuCoreTelemetry
import pc.shared.protocol.GpuTelemetry
import pc.shared.protocol.MemoryTelemetry
import pc.shared.protocol.NetworkTelemetry
import pc.shared.protocol.TelemetryFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class TelemetryStoreTest {

    private fun sampleFrame(deviceId: String, ts: Long, freqKHz: Int, tempDeciC: Int = 350): TelemetryFrame =
        TelemetryFrame(
            msgId = "m-$ts",
            deviceId = deviceId,
            ts = ts,
            cpu = listOf(CpuCoreTelemetry(core = 0, freqKHz = freqKHz, loadPct = 50.0)),
            gpu = GpuTelemetry(freqKHz = 500_000, loadPct = 30.0),
            battery = BatteryTelemetry(
                tempDeciC = tempDeciC,
                currentMa = 400,
                voltageMv = 4000,
                levelPct = 80,
                charging = false,
            ),
            mem = MemoryTelemetry(totalMb = 8000, usedMb = 4000, availableMb = 4000),
            net = NetworkTelemetry(type = "wifi"),
        )

    @Test
    fun ringBufferOverwritesOldestOnOverflow() {
        val ring = RingBuffer<Int>(capacity = 3)
        ring.add(1)
        ring.add(2)
        ring.add(3)
        assertEquals(listOf(1, 2, 3), ring.toList())

        ring.add(4)
        assertEquals(listOf(2, 3, 4), ring.toList())
        assertEquals(3, ring.size)

        ring.add(5)
        ring.add(6)
        assertEquals(listOf(4, 5, 6), ring.toList())
        assertEquals(6, ring.lastOrNull())
    }

    @Test
    fun telemetryStoreMaintains60sRealtimeAnd5MinTrendWindows() {
        val store = TelemetryStore()
        // 寫入 75 秒資料（每秒 1 幀）：即時窗應保留最後 60 幀，趨勢窗（5 秒分桶）應有 15 個點
        for (sec in 0 until 75) {
            store.record(sampleFrame("dev-1", ts = sec * 1_000L, freqKHz = 1_000_000 + sec * 1_000))
        }

        val history = assertNotNull(store.getHistory("dev-1"))
        assertEquals(60, history.realtimeFrames.size)
        assertEquals(15_000L, history.realtimeFrames.first().ts)
        assertEquals(74_000L, history.realtimeFrames.last().ts)
        assertEquals(15, history.trendFrames.size)
        assertEquals(74_000L, history.latest?.ts)
    }

    @Test
    fun trendWindowOverwritesOldestBeyond60Buckets() {
        val store = TelemetryStore()
        // 65 個 5 秒桶 = 325 秒
        for (bucket in 0 until 65) {
            store.record(sampleFrame("dev-trend", ts = bucket * 5_000L, freqKHz = 1_000_000 + bucket))
        }

        val history = assertNotNull(store.getHistory("dev-trend"))
        assertEquals(60, history.trendFrames.size)
        assertEquals(5 * 5_000L, history.trendFrames.first().ts)
        assertEquals(64 * 5_000L, history.trendFrames.last().ts)
    }
}
