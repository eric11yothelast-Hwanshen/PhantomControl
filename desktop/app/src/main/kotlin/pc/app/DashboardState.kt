package pc.app

import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.core.DeviceTelemetryHistory
import pc.shared.protocol.TelemetryFrame
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 遙測圖表時間視窗模式。
 */
enum class TelemetryWindow(val label: String) {
    REALTIME_60S("60 秒即時（1s）"),
    TREND_5M("5 分鐘趨勢（5s）"),
}

/**
 * 單顆 CPU 核心的折線資料序列（單位 MHz）。
 */
data class CoreFreqSeries(
    val coreIndex: Int,
    val pointsMHz: List<Float>,
    val latestMHz: Int,
)

/**
 * 電池溫度（°C）與電流（mA）雙軸折線資料序列。
 */
data class BatteryDualSeries(
    val tempC: List<Float>,
    val currentMa: List<Float>,
    val minTempC: Float,
    val maxTempC: Float,
    val minCurrentMa: Float,
    val maxCurrentMa: Float,
)

/**
 * 單張裝置儀表板卡片的純資料 UI 狀態。
 */
data class DeviceCardUiState(
    val deviceId: String,
    val title: String,
    val subtitle: String,
    val online: Boolean,
    val batteryLevelPct: Int?,
    val tempC: Float?,
    val currentMa: Int?,
    val charging: Boolean,
    val ramUsedMb: Int,
    val ramTotalMb: Int,
    val ramUsageFraction: Float,
    val networkChipLabel: String,
    val gpuLabel: String,
    val cpuSeries: List<CoreFreqSeries>,
    val cpuMaxMHz: Float,
    val batterySeries: BatteryDualSeries,
    val totalCoreCount: Int,
)

/**
 * 儀表板純函數轉換器：將 [DeviceManager] 與 [TelemetryStore] 的原始資料對應為 [DeviceCardUiState] 與圖表座標。
 */
object DashboardStateMapper {
    const val MAX_DISPLAYED_CORES: Int = 8
    const val CHART_SLOT_COUNT: Int = 60

    fun buildDeviceCardUiStates(
        devices: List<DeviceSnapshot>,
        histories: Map<String, DeviceTelemetryHistory>,
        window: TelemetryWindow,
    ): List<DeviceCardUiState> {
        val deviceById = devices.associateBy { it.deviceId }
        val allIds = (deviceById.keys + histories.keys).sorted()

        return allIds.map { deviceId ->
            val snapshot = deviceById[deviceId]
            val history = histories[deviceId]
            val online = snapshot?.status == DeviceStatus.ONLINE
            val frames = when (window) {
                TelemetryWindow.REALTIME_60S -> history?.realtimeFrames.orEmpty()
                TelemetryWindow.TREND_5M -> history?.trendFrames.orEmpty()
            }
            val latest = history?.latest ?: frames.lastOrNull()

            val title = if (snapshot != null) {
                "${snapshot.deviceInfo.brand} ${snapshot.deviceInfo.model}".trim()
            } else {
                deviceId
            }
            val subtitle = if (snapshot != null) {
                "Android ${snapshot.deviceInfo.androidVersion} · $deviceId"
            } else {
                "離線快取 · $deviceId"
            }

            val cpuSeries = buildCpuSeries(frames)
            val cpuMaxMHz = max(
                1000f,
                cpuSeries.flatMap { it.pointsMHz }.maxOrNull()?.let { ceilToStep(it, 500f) } ?: 3000f,
            )
            val batterySeries = buildBatteryDualSeries(frames)

            val ramTotal = latest?.mem?.totalMb ?: 0
            val ramUsed = latest?.mem?.usedMb
                ?: if (ramTotal > 0 && latest?.mem?.availableMb != null) {
                    (ramTotal - latest.mem.availableMb!!).coerceAtLeast(0)
                } else {
                    0
                }
            val ramFraction = if (ramTotal > 0) (ramUsed.toFloat() / ramTotal.toFloat()).coerceIn(0f, 1f) else 0f

            val gpuLabel = latest?.gpu?.let { gpu ->
                val freqStr = gpu.freqKHz?.let { "${it / 1000} MHz" } ?: "N/A"
                val loadStr = gpu.loadPct?.let { " ${it.roundToInt()}%" } ?: ""
                "$freqStr$loadStr"
            } ?: "N/A"

            DeviceCardUiState(
                deviceId = deviceId,
                title = title,
                subtitle = subtitle,
                online = online,
                batteryLevelPct = latest?.battery?.levelPct,
                tempC = latest?.battery?.tempDeciC?.let { it / 10f },
                currentMa = latest?.battery?.currentMa,
                charging = latest?.battery?.charging == true,
                ramUsedMb = ramUsed,
                ramTotalMb = ramTotal,
                ramUsageFraction = ramFraction,
                networkChipLabel = formatNetworkLabel(latest),
                gpuLabel = gpuLabel,
                cpuSeries = cpuSeries,
                cpuMaxMHz = cpuMaxMHz,
                batterySeries = batterySeries,
                totalCoreCount = latest?.cpu?.size ?: 0,
            )
        }
    }

    /**
     * 將遙測幀列表轉為每顆 CPU 核心的 MHz 序列；若超過 8 核心，取最新頻率最高的 8 顆核心並依核心編號排序。
     */
    fun buildCpuSeries(frames: List<TelemetryFrame>): List<CoreFreqSeries> {
        if (frames.isEmpty()) return emptyList()
        val allCoreIds = frames.flatMap { frame -> frame.cpu.map { it.core } }.distinct().sorted()
        val latestByCore = frames.last().cpu.associateBy { it.core }

        val selectedCores = if (allCoreIds.size <= MAX_DISPLAYED_CORES) {
            allCoreIds
        } else {
            allCoreIds
                .sortedWith(
                    compareByDescending<Int> { latestByCore[it]?.freqKHz ?: 0 }
                        .thenBy { it },
                )
                .take(MAX_DISPLAYED_CORES)
                .sorted()
        }

        return selectedCores.map { coreId ->
            val points = frames.map { frame ->
                val kHz = frame.cpu.firstOrNull { it.core == coreId }?.freqKHz ?: 0
                kHz / 1000f
            }
            CoreFreqSeries(
                coreIndex = coreId,
                pointsMHz = points,
                latestMHz = ((latestByCore[coreId]?.freqKHz ?: 0) / 1000),
            )
        }
    }

    fun buildBatteryDualSeries(frames: List<TelemetryFrame>): BatteryDualSeries {
        val temps = frames.map { (it.battery.tempDeciC ?: 0) / 10f }
        val currents = frames.map { (it.battery.currentMa ?: 0).toFloat() }

        val minTemp = (temps.minOrNull()?.coerceAtMost(20f) ?: 20f)
        val maxTemp = max(50f, temps.maxOrNull()?.let { ceilToStep(it, 5f) } ?: 50f)

        val minCurr = currents.minOrNull()?.coerceAtMost(0f) ?: -500f
        val maxCurr = max(500f, currents.maxOrNull()?.let { ceilToStep(it, 250f) } ?: 1000f)

        return BatteryDualSeries(
            tempC = temps,
            currentMa = currents,
            minTempC = minTemp,
            maxTempC = maxTemp,
            minCurrentMa = minCurr,
            maxCurrentMa = maxCurr,
        )
    }

    fun formatNetworkLabel(frame: TelemetryFrame?): String {
        val net = frame?.net ?: return "無資料"
        return when (net.type?.lowercase()) {
            "wifi" -> "Wi-Fi"
            "ethernet" -> "乙太網路"
            "cellular" -> when (net.cellularGen?.lowercase()) {
                "5g" -> "5G"
                "4g" -> "4G"
                else -> "行動網路"
            }
            "none" -> "無網路"
            else -> net.type ?: "無資料"
        }
    }

    /**
     * 將第 [index] 筆資料點對齊右端固定 60 點寬度的 X 座標（0..width）。
     */
    fun mapSlotToX(
        index: Int,
        pointCount: Int,
        width: Float,
        slotCount: Int = CHART_SLOT_COUNT,
    ): Float {
        if (slotCount <= 1 || width <= 0f) return 0f
        val offset = (slotCount - pointCount).coerceAtLeast(0)
        val slot = (offset + index).coerceIn(0, slotCount - 1)
        return (slot.toFloat() / (slotCount - 1).toFloat()) * width
    }

    /**
     * 將數值正規化為 Canvas Y 座標（0=頂部最大值，height=底部最小值）。
     */
    fun mapValueToY(
        value: Float,
        minVal: Float,
        maxVal: Float,
        height: Float,
    ): Float {
        if (height <= 0f) return 0f
        val range = (maxVal - minVal).takeIf { it > 0.0001f } ?: 1f
        val fraction = ((value - minVal) / range).coerceIn(0f, 1f)
        return height * (1f - fraction)
    }

    private fun ceilToStep(value: Float, step: Float): Float {
        if (value <= 0f) return step
        val k = kotlin.math.ceil((value / step).toDouble()).toFloat()
        return k * step
    }
}
