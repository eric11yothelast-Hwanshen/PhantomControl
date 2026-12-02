package pc.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pc.service.TelemetryResult
import pc.shared.protocol.BatteryTelemetry
import pc.shared.protocol.CpuCoreTelemetry
import pc.shared.protocol.GpuTelemetry
import pc.shared.protocol.MemoryTelemetry
import pc.shared.protocol.NetworkTelemetry
import pc.shared.protocol.TelemetryFrame
import java.util.UUID

/**
 * 遙測排程傳送器：
 * - 僅於連線狀態為 [ConnectionState.Connected] 時依 `telemetryIntervalMs` 週期呼叫 AIDL 採集硬體遙測並推送 `telemetry.frame`。
 * - 裝置離線或重連中自動暫停，避免無效耗電與阻塞。
 */
class TelemetrySender(
    private val connectionState: StateFlow<ConnectionState>,
    private val deviceIdProvider: () -> String,
    private val collectTelemetry: suspend () -> TelemetryResult?,
    private val sendFrame: suspend (TelemetryFrame) -> Boolean,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val intervalOverrideMsProvider: () -> Long? = { null },
) {
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        stop()
        job = scope.launch {
            connectionState.collectLatest { state ->
                if (state !is ConnectionState.Connected) return@collectLatest
                while (isActive) {
                    val intervalMs = (intervalOverrideMsProvider() ?: state.telemetryIntervalMs.toLong())
                        .coerceAtLeast(MIN_INTERVAL_MS)
                    val startMs = clockMs()
                    val result = runCatching { collectTelemetry() }.getOrNull()
                    if (result != null) {
                        val frame = toTelemetryFrame(
                            result = result,
                            deviceId = deviceIdProvider(),
                            msgId = idGenerator(),
                            ts = clockMs(),
                        )
                        runCatching { sendFrame(frame) }
                    }
                    val elapsed = (clockMs() - startMs).coerceAtLeast(0L)
                    val remaining = (intervalMs - elapsed).coerceAtLeast(MIN_SLEEP_MS)
                    delayFn(remaining)
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    companion object {
        const val DEFAULT_INTERVAL_MS: Int = 1_000
        private const val MIN_INTERVAL_MS: Long = 200L
        private const val MIN_SLEEP_MS: Long = 50L

        /**
         * 將 AIDL 回傳之 [TelemetryResult] 轉換為符合 `docs/PROTOCOL.md` schema 的 [TelemetryFrame]。
         */
        fun toTelemetryFrame(
            result: TelemetryResult,
            deviceId: String,
            msgId: String,
            ts: Long,
        ): TelemetryFrame {
            val totalMb = result.mem.totalMb.coerceAtLeast(0)
            val availableMb = result.mem.availableMb.coerceIn(0, totalMb)
            val usedMb = (totalMb - availableMb).coerceAtLeast(0)

            return TelemetryFrame(
                msgId = msgId,
                deviceId = deviceId,
                ts = ts,
                cpu = result.cpuCores.map { core ->
                    CpuCoreTelemetry(
                        core = core.core,
                        freqKHz = core.freqKHz,
                        minFreqKHz = core.minFreqKHz.takeIf { it > 0 },
                        maxFreqKHz = core.maxFreqKHz.takeIf { it > 0 },
                        loadPct = core.loadPct,
                    )
                },
                gpu = result.gpu?.let { gpu ->
                    GpuTelemetry(
                        freqKHz = gpu.freqKHz,
                        loadPct = gpu.loadPct,
                    )
                },
                battery = BatteryTelemetry(
                    tempDeciC = result.battery.tempDeciC,
                    currentMa = result.battery.currentMa,
                    voltageMv = result.battery.voltageMv,
                    levelPct = result.battery.levelPct,
                    charging = result.battery.charging,
                ),
                mem = MemoryTelemetry(
                    totalMb = totalMb,
                    usedMb = usedMb,
                    availableMb = availableMb,
                ),
                net = NetworkTelemetry(
                    type = result.netType,
                    cellularGen = result.cellularGen,
                ),
            )
        }
    }
}
