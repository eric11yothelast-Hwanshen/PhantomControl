package pc.core

import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.PowerSnapshotResult
import pc.shared.protocol.ProcSnapshotArgs
import java.util.concurrent.ConcurrentHashMap

/**
 * 單一套件剝權前之快照（鐵律③：先快照、後修改、可完整還原）。
 */
data class WakelockStripSnapshot(
    val deviceId: String,
    val packageName: String,
    val previousOps: Map<String, String>,
    val beforeSnapshot: PowerSnapshotResult?,
)

/**
 * 可疑套件綜合評分摘要（長時 wakelock 與高喚醒次數排序置頂）。
 */
data class SuspiciousPackageSummary(
    val packageName: String,
    val wakelockCount: Int,
    val totalHeldMs: Long?,
    val totalWakeups: Int?,
    val score: Long,
)

/**
 * 剝權前後量化對比差異（任一側缺少欄位時對應 diff 保持 null，絕不造假數字）。
 */
data class WakelockDiff(
    val packageName: String,
    val beforeWakelockCount: Int,
    val afterWakelockCount: Int,
    val deltaWakelockCount: Int,
    val beforeHeldMs: Long?,
    val afterHeldMs: Long?,
    val deltaHeldMs: Long?,
    val beforeWakeups: Int?,
    val afterWakeups: Int?,
    val deltaWakeups: Int?,
)

/**
 * 喚醒鎖獵殺 v2 核心服務：
 * - 重用既有 `proc.snapshot { scope = "power" }` 與 [ProcessControlService]（`appops.query` / `appops.set`）
 * - 剝權前必先快取 `RUN_IN_BACKGROUND` 與 `WAKE_LOCK` 原值，並提供一鍵完整還原
 */
class WakelockHunterService(
    private val commandRouter: CommandRouter,
    private val processService: ProcessControlService = ProcessControlService(commandRouter),
) {
    private val stripSnapshots = ConcurrentHashMap<String, WakelockStripSnapshot>()

    fun getStrippedPackages(deviceId: String): List<WakelockStripSnapshot> =
        stripSnapshots.values.filter { it.deviceId == deviceId }.sortedBy { it.packageName }

    fun getStripSnapshot(deviceId: String, packageName: String): WakelockStripSnapshot? =
        stripSnapshots["$deviceId::$packageName"]

    /**
     * 擷取裝置電源與喚醒鎖快照；`includeBatteryStats = true` 會觸發 `dumpsys batterystats --charged`（可能耗時 10 秒以上）。
     */
    suspend fun capturePowerSnapshot(
        deviceId: String,
        includeBatteryStats: Boolean = false,
    ): Pair<CmdResult, PowerSnapshotResult?> {
        val args = EnvelopeCodec.json.encodeToJsonElement(
            ProcSnapshotArgs(scope = "power", includeBatteryStats = includeBatteryStats),
        ).jsonObject
        val timeout = if (includeBatteryStats) 45_000 else CommandRegistry.DEFAULT_TIMEOUT_MS
        val res = commandRouter.dispatch(deviceId, CommandRegistry.PROC_SNAPSHOT, args, timeoutMs = timeout)
        val parsed = res.data?.let {
            runCatching { EnvelopeCodec.json.decodeFromJsonElement<PowerSnapshotResult>(it) }.getOrNull()
        }
        return res to parsed
    }

    /**
     * 一鍵剝權：先快照原 AppOps 模式與剝權前 power snapshot，再將 `RUN_IN_BACKGROUND` 與 `WAKE_LOCK` 設為 `ignore`。
     */
    suspend fun stripPackage(
        deviceId: String,
        packageName: String,
        beforeSnapshot: PowerSnapshotResult? = null,
    ): Pair<Boolean, String> {
        val key = "$deviceId::$packageName"
        val (queryRes, ops) = processService.queryAppOps(deviceId, packageName)
        if (!queryRes.ok) {
            return false to "查詢原 AppOps 權限失敗（取消剝權以確保可還原）：${queryRes.error?.message}"
        }

        val opMap = ops.associate { it.op.uppercase() to it.mode.lowercase() }
        val previousOps = TARGET_OPS.associateWith { op -> opMap[op] ?: "default" }
        val snapBefore = beforeSnapshot ?: capturePowerSnapshot(deviceId, includeBatteryStats = false).second

        if (!stripSnapshots.containsKey(key)) {
            stripSnapshots[key] = WakelockStripSnapshot(
                deviceId = deviceId,
                packageName = packageName,
                previousOps = previousOps,
                beforeSnapshot = snapBefore,
            )
        }

        for (op in TARGET_OPS) {
            val setRes = processService.setAppOp(deviceId, packageName, op, "ignore")
            if (!setRes.ok) {
                return false to "設定 $op=ignore 失敗：${setRes.error?.message}"
            }
        }
        return true to "已將 $packageName 之 ${TARGET_OPS.joinToString("/")} 設為 ignore（原值已快取）"
    }

    /**
     * 一鍵還原：依快取原值逐項回寫 AppOps。
     */
    suspend fun restorePackage(deviceId: String, packageName: String): Pair<Boolean, String> {
        val key = "$deviceId::$packageName"
        val snapshot = stripSnapshots[key]
            ?: return false to "找不到 $packageName 的剝權快照"

        for ((op, prevMode) in snapshot.previousOps) {
            val res = processService.setAppOp(deviceId, packageName, op, prevMode)
            if (!res.ok) {
                return false to "還原 $op=$prevMode 失敗：${res.error?.message}"
            }
        }
        stripSnapshots.remove(key)
        return true to "已完整還原 $packageName 之原 AppOps 設定"
    }

    companion object {
        val TARGET_OPS: List<String> = listOf("RUN_IN_BACKGROUND", "WAKE_LOCK")

        /**
         * 依持有時長與背景喚醒次數綜合排序可疑套件（置頂最異常者）。
         */
        fun rankSuspiciousPackages(snapshot: PowerSnapshotResult): List<SuspiciousPackageSummary> {
            val grouped = snapshot.wakelocks
                .filter { !it.packageName.isNullOrBlank() }
                .groupBy { it.packageName!! }

            return grouped.map { (pkg, list) ->
                val heldValues = list.mapNotNull { it.heldMs }
                val totalHeld = if (heldValues.isEmpty()) null else heldValues.sum()
                val wakeupValues = list.mapNotNull { it.wakeupCount }
                val totalWakeups = if (wakeupValues.isEmpty()) null else wakeupValues.sum()
                val score = (totalHeld ?: 0L) + (totalWakeups?.toLong() ?: 0L) * 5_000L + list.size * 1_000L
                SuspiciousPackageSummary(
                    packageName = pkg,
                    wakelockCount = list.size,
                    totalHeldMs = totalHeld,
                    totalWakeups = totalWakeups,
                    score = score,
                )
            }.sortedByDescending { it.score }
        }

        /**
         * 計算剝權前後之量化差異（缺欄位維持 null，不造假）。
         */
        fun computeDiff(
            packageName: String,
            before: PowerSnapshotResult,
            after: PowerSnapshotResult,
        ): WakelockDiff {
            val beforeEntries = before.wakelocks.filter { it.packageName == packageName }
            val afterEntries = after.wakelocks.filter { it.packageName == packageName }

            val beforeHeldList = beforeEntries.mapNotNull { it.heldMs }
            val afterHeldList = afterEntries.mapNotNull { it.heldMs }
            val beforeHeld = when {
                beforeHeldList.isNotEmpty() -> beforeHeldList.sum()
                before.availability.heldDuration -> 0L
                else -> null
            }
            val afterHeld = when {
                afterHeldList.isNotEmpty() -> afterHeldList.sum()
                after.availability.heldDuration -> 0L
                else -> null
            }
            val deltaHeld = if (beforeHeld != null && afterHeld != null) afterHeld - beforeHeld else null

            val beforeWakeList = beforeEntries.mapNotNull { it.wakeupCount }
            val afterWakeList = afterEntries.mapNotNull { it.wakeupCount }
            val beforeWake = when {
                beforeWakeList.isNotEmpty() -> beforeWakeList.sum()
                before.availability.batteryStatsWakeups -> 0
                else -> null
            }
            val afterWake = when {
                afterWakeList.isNotEmpty() -> afterWakeList.sum()
                after.availability.batteryStatsWakeups -> 0
                else -> null
            }
            val deltaWake = if (beforeWake != null && afterWake != null) afterWake - beforeWake else null

            return WakelockDiff(
                packageName = packageName,
                beforeWakelockCount = beforeEntries.size,
                afterWakelockCount = afterEntries.size,
                deltaWakelockCount = afterEntries.size - beforeEntries.size,
                beforeHeldMs = beforeHeld,
                afterHeldMs = afterHeld,
                deltaHeldMs = deltaHeld,
                beforeWakeups = beforeWake,
                afterWakeups = afterWake,
                deltaWakeups = deltaWake,
            )
        }
    }
}
