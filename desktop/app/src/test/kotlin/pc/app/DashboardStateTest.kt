package pc.app

import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.core.TelemetryStore
import pc.shared.protocol.BatteryTelemetry
import pc.shared.protocol.CpuCoreTelemetry
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.GpuTelemetry
import pc.shared.protocol.MemoryTelemetry
import pc.shared.protocol.NetworkTelemetry
import pc.shared.protocol.TelemetryFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DashboardStateTest {

    private fun sampleInfo(model: String) = DeviceInfo(
        model = model,
        brand = "Phantom",
        androidVersion = "15",
        sdkInt = 35,
        screenSize = "1080x2400",
        isTablet = false,
        batteryCapacityMah = 5000,
    )

    private fun sampleFrame(
        deviceId: String,
        ts: Long,
        coreCount: Int = 4,
        gpu: GpuTelemetry? = GpuTelemetry(650_000, 40.0),
        netType: String = "wifi",
        cellularGen: String? = null,
    ): TelemetryFrame = TelemetryFrame(
        msgId = "m-$ts",
        deviceId = deviceId,
        ts = ts,
        cpu = (0 until coreCount).map { core ->
            CpuCoreTelemetry(
                core = core,
                freqKHz = (1_000 + core * 200) * 1_000,
                loadPct = 20.0 + core * 5.0,
            )
        },
        gpu = gpu,
        battery = BatteryTelemetry(
            tempDeciC = 365,
            currentMa = 450,
            voltageMv = 4000,
            levelPct = 85,
            charging = false,
        ),
        mem = MemoryTelemetry(totalMb = 8000, usedMb = 4800, availableMb = 3200),
        net = NetworkTelemetry(type = netType, cellularGen = cellularGen),
    )

    @Test
    fun retainsOfflineDeviceSnapshotAndSwitchesBetween60sAnd5mWindows() {
        val store = TelemetryStore()
        // 寫入 15 秒資料（15 幀即時、3 個 5 秒趨勢點）
        for (sec in 0 until 15) {
            store.record(sampleFrame("dev-online", ts = sec * 1_000L, netType = "cellular", cellularGen = "5g"))
        }
        store.record(sampleFrame("dev-offline", ts = 1_000L, gpu = null, netType = "wifi"))

        val devices = listOf(
            DeviceSnapshot("dev-online", sampleInfo("Pixel 9"), listOf("telemetry"), 15_000L, DeviceStatus.ONLINE),
            DeviceSnapshot("dev-offline", sampleInfo("Tab S9"), listOf("telemetry"), 1_000L, DeviceStatus.OFFLINE),
        )

        val realtimeCards = DashboardStateMapper.buildDeviceCardUiStates(
            devices = devices,
            histories = store.histories.value,
            window = TelemetryWindow.REALTIME_60S,
        )
        assertEquals(2, realtimeCards.size)

        val onlineCard = realtimeCards.first { it.deviceId == "dev-online" }
        assertTrue(onlineCard.online)
        assertEquals("5G", onlineCard.networkChipLabel)
        assertEquals(15, onlineCard.cpuSeries.first().pointsMHz.size)
        assertEquals(0.6f, onlineCard.ramUsageFraction)

        val offlineCard = realtimeCards.first { it.deviceId == "dev-offline" }
        assertFalse(offlineCard.online)
        assertEquals("N/A", offlineCard.gpuLabel)
        assertEquals(85, offlineCard.batteryLevelPct)

        val trendCards = DashboardStateMapper.buildDeviceCardUiStates(
            devices = devices,
            histories = store.histories.value,
            window = TelemetryWindow.TREND_5M,
        )
        val trendOnline = trendCards.first { it.deviceId == "dev-online" }
        assertEquals(3, trendOnline.cpuSeries.first().pointsMHz.size)
    }

    @Test
    fun limitsCpuSeriesToTop8HighestFrequencyCoresWhenOver8Cores() {
        val frame = sampleFrame("dev-12core", ts = 1_000L, coreCount = 12)
        val series = DashboardStateMapper.buildCpuSeries(listOf(frame))
        assertEquals(8, series.size)
        // 核心 4..11 頻率最高，應保留並依核心編號排序
        assertEquals(listOf(4, 5, 6, 7, 8, 9, 10, 11), series.map { it.coreIndex })
    }

    @Test
    fun chartCoordinateMappingAlignsRightTo60SlotsAndNormalizesY() {
        // 只有 10 個點時，第 9 點（最新點）應落在最右端 width=600f
        assertEquals(600f, DashboardStateMapper.mapSlotToX(9, pointCount = 10, width = 600f))
        assertEquals(0f, DashboardStateMapper.mapSlotToX(0, pointCount = 60, width = 600f))

        // Y 軸：最大值在頂部 0f，最小值在底部 height=100f
        assertEquals(0f, DashboardStateMapper.mapValueToY(3000f, 0f, 3000f, 100f))
        assertEquals(100f, DashboardStateMapper.mapValueToY(0f, 0f, 3000f, 100f))
        assertEquals(50f, DashboardStateMapper.mapValueToY(1500f, 0f, 3000f, 100f))
    }
}
