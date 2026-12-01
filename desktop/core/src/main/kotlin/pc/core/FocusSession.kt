package pc.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.GrayscaleSetArgs

/**
 * 番茄鐘專注狀態機階段。
 */
enum class FocusPhase(val label: String) {
    IDLE("待機"),
    FOCUS("專注中"),
    BREAK("休息中"),
    PAUSED("已暫停"),
}

/**
 * 番茄鐘與多裝置灰階連動狀態快照。
 */
data class FocusSessionState(
    val phase: FocusPhase = FocusPhase.IDLE,
    val pausedFromPhase: FocusPhase? = null,
    val remainingSeconds: Int = FocusSession.DEFAULT_FOCUS_SECONDS,
    val focusDurationSeconds: Int = FocusSession.DEFAULT_FOCUS_SECONDS,
    val breakDurationSeconds: Int = FocusSession.DEFAULT_BREAK_SECONDS,
    val completedCycles: Int = 0,
    val whitelist: List<String> = FocusSession.DEFAULT_WHITELIST,
    val deviceGrayscaleApplied: Map<String, Boolean> = emptyMap(),
)

/**
 * 番茄鐘灰階專注工作階段（`desktop:core`）：
 * - 25 分鐘專注／5 分鐘休息循環；支援開始、暫停（於 FOCUS 或 BREAK 皆可暫停並續行）、重設。
 * - 進入專注階段時對所有上線裝置下達 `grayscale.set(enabled = true, whitelist)`；
 *   進入休息或重設時對所有曾灰階化與上線裝置下達 `grayscale.set(enabled = false)` 還原彩色。
 */
class FocusSession(
    private val gateway: SceneCommandGateway,
    focusDurationSeconds: Int = DEFAULT_FOCUS_SECONDS,
    breakDurationSeconds: Int = DEFAULT_BREAK_SECONDS,
) {
    private val affectedDevices = LinkedHashSet<String>()
    private val _state = MutableStateFlow(
        FocusSessionState(
            remainingSeconds = focusDurationSeconds,
            focusDurationSeconds = focusDurationSeconds,
            breakDurationSeconds = breakDurationSeconds,
        ),
    )
    val state: StateFlow<FocusSessionState> = _state.asStateFlow()

    private var tickerJob: Job? = null

    fun startTicker(scope: CoroutineScope) {
        stopTicker()
        tickerJob = scope.launch {
            while (isActive) {
                delay(1_000L)
                tick()
            }
        }
    }

    fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    fun updateWhitelist(packages: List<String>) {
        val cleaned = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        _state.value = _state.value.copy(whitelist = cleaned)
    }

    /**
     * 開始或繼續番茄鐘：
     * - `IDLE` → `FOCUS`（啟用灰階）
     * - `PAUSED` → 恢復至 `pausedFromPhase`（若恢復回 `FOCUS` 則確認灰階開啟）
     */
    suspend fun start() {
        val cur = _state.value
        when (cur.phase) {
            FocusPhase.IDLE -> {
                _state.value = cur.copy(
                    phase = FocusPhase.FOCUS,
                    pausedFromPhase = null,
                    remainingSeconds = cur.focusDurationSeconds,
                )
                applyGrayscaleToAll(enabled = true)
            }

            FocusPhase.PAUSED -> {
                val target = cur.pausedFromPhase ?: FocusPhase.FOCUS
                _state.value = cur.copy(
                    phase = target,
                    pausedFromPhase = null,
                )
                if (target == FocusPhase.FOCUS) {
                    applyGrayscaleToAll(enabled = true)
                }
            }

            FocusPhase.FOCUS, FocusPhase.BREAK -> Unit
        }
    }

    /**
     * 暫停計時（保留暫停前為 `FOCUS` 或 `BREAK`）。
     */
    fun pause() {
        val cur = _state.value
        if (cur.phase == FocusPhase.FOCUS || cur.phase == FocusPhase.BREAK) {
            _state.value = cur.copy(
                phase = FocusPhase.PAUSED,
                pausedFromPhase = cur.phase,
            )
        }
    }

    /**
     * 重設番茄鐘至 `IDLE`，並還原全部裝置為彩色顯示。
     */
    suspend fun reset() {
        val cur = _state.value
        _state.value = cur.copy(
            phase = FocusPhase.IDLE,
            pausedFromPhase = null,
            remainingSeconds = cur.focusDurationSeconds,
        )
        applyGrayscaleToAll(enabled = false)
    }

    /**
     * 每秒推進一次狀態機（可由計時器或單元測試直接呼叫）。
     */
    suspend fun tick() {
        val cur = _state.value
        if (cur.phase != FocusPhase.FOCUS && cur.phase != FocusPhase.BREAK) return

        val nextSec = cur.remainingSeconds - 1
        if (nextSec > 0) {
            _state.value = cur.copy(remainingSeconds = nextSec)
            return
        }

        if (cur.phase == FocusPhase.FOCUS) {
            _state.value = cur.copy(
                phase = FocusPhase.BREAK,
                remainingSeconds = cur.breakDurationSeconds,
                completedCycles = cur.completedCycles + 1,
            )
            applyGrayscaleToAll(enabled = false)
        } else {
            _state.value = cur.copy(
                phase = FocusPhase.FOCUS,
                remainingSeconds = cur.focusDurationSeconds,
            )
            applyGrayscaleToAll(enabled = true)
        }
    }

    private suspend fun applyGrayscaleToAll(enabled: Boolean) {
        val online = gateway.listOnlineDeviceIds()
        val targets = if (enabled) {
            affectedDevices.addAll(online)
            online
        } else {
            val all = (affectedDevices + online).distinct()
            affectedDevices.clear()
            all
        }

        val args = EnvelopeCodec.json.encodeToJsonElement(
            GrayscaleSetArgs(
                enabled = enabled,
                whitelist = if (enabled) _state.value.whitelist else emptyList(),
            ),
        ).jsonObject

        val statusMap = LinkedHashMap(_state.value.deviceGrayscaleApplied)
        for (devId in targets) {
            val res = runCatching {
                gateway.dispatch(devId, CommandRegistry.GRAYSCALE_SET, args)
            }.getOrNull()
            if (res?.ok == true) {
                statusMap[devId] = enabled
            } else if (!enabled) {
                statusMap[devId] = false
            }
        }
        _state.value = _state.value.copy(deviceGrayscaleApplied = statusMap)
    }

    companion object {
        const val DEFAULT_FOCUS_SECONDS: Int = 25 * 60
        const val DEFAULT_BREAK_SECONDS: Int = 5 * 60

        val DEFAULT_WHITELIST: List<String> = listOf(
            "com.android.camera",
            "com.google.android.GoogleCamera",
        )
    }
}
