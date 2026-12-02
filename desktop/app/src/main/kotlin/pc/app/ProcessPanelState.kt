package pc.app

import pc.shared.protocol.ProcessMemoryEntry

/**
 * 行程表格排序欄位。
 */
enum class ProcessSortColumn {
    PACKAGE,
    PID,
    RSS,
    PSS,
}

/**
 * 需經使用者二次確認的破壞性操作型別。
 */
sealed interface DestructiveProcessAction {
    val packageName: String
    val title: String
    val description: String

    data class ForceStop(override val packageName: String) : DestructiveProcessAction {
        override val title: String = "確認強制停止應用程式？"
        override val description: String = "將對 $packageName 執行 am force-stop，該行程會立即終止。"
    }

    data class RevokeBackgroundAndWakeLock(override val packageName: String) : DestructiveProcessAction {
        override val title: String = "確認剝奪背景與喚醒鎖權限？"
        override val description: String = "將對 $packageName 設定 RUN_IN_BACKGROUND 與 WAKE_LOCK 為 ignore。"
    }

    data class RestoreDefaultAppOps(override val packageName: String) : DestructiveProcessAction {
        override val title: String = "確認還原 AppOps 為預設值？"
        override val description: String = "將對 $packageName 還原 RUN_IN_BACKGROUND 與 WAKE_LOCK 為 default。"
    }
}

/**
 * 破壞性操作確認狀態機（純資料不可變狀態，便於單元測試）。
 */
data class ConfirmationFlowState(
    val pendingAction: DestructiveProcessAction? = null,
    val confirmedHistory: List<DestructiveProcessAction> = emptyList(),
) {
    fun request(action: DestructiveProcessAction): ConfirmationFlowState =
        copy(pendingAction = action)

    fun cancel(): ConfirmationFlowState =
        copy(pendingAction = null)

    fun confirm(): Pair<ConfirmationFlowState, DestructiveProcessAction?> {
        val action = pendingAction ?: return this to null
        return copy(
            pendingAction = null,
            confirmedHistory = confirmedHistory + action,
        ) to action
    }
}

/**
 * 行程表格排序與搜尋過濾純函數工具。
 */
object ProcessTableFilter {
    fun apply(
        processes: List<ProcessMemoryEntry>,
        query: String,
        sortColumn: ProcessSortColumn,
        ascending: Boolean,
    ): List<ProcessMemoryEntry> {
        val trimmed = query.trim().lowercase()
        val filtered = if (trimmed.isEmpty()) {
            processes
        } else {
            processes.filter {
                it.packageName.lowercase().contains(trimmed) || it.pid.toString().contains(trimmed)
            }
        }

        val comparator = when (sortColumn) {
            ProcessSortColumn.PACKAGE -> compareBy<ProcessMemoryEntry> { it.packageName.lowercase() }
            ProcessSortColumn.PID -> compareBy<ProcessMemoryEntry> { it.pid }
            ProcessSortColumn.RSS -> compareBy<ProcessMemoryEntry> { it.rssMb }
            ProcessSortColumn.PSS -> compareBy<ProcessMemoryEntry> { it.pssMb }
        }
        return if (ascending) filtered.sortedWith(comparator) else filtered.sortedWith(comparator.reversed())
    }
}
