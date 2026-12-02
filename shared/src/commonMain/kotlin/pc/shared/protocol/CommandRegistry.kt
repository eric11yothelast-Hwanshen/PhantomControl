package pc.shared.protocol

import kotlinx.serialization.Serializable

/**
 * 通訊協議主版本（不相容變更才遞增）。
 */
const val PROTOCOL_VERSION: Int = 1

/**
 * 命令註冊表版本（向後相容新增命令/欄位時遞增）。
 */
const val PROTOCOL_REGISTRY_VERSION: Int = 3

/**
 * 所有協議錯誤碼常數（對應 docs/PROTOCOL.md §9）。
 */
object ErrorCodes {
    const val AUTH_DENIED = "auth_denied"
    const val CAPABILITY_MISSING = "capability_missing"
    const val COMMAND_TIMEOUT = "command_timeout"
    const val SHELL_FAILED = "shell_failed"
    const val UNSUPPORTED = "unsupported"
    const val PROTOCOL_VIOLATION = "protocol_violation"

    val ALL: Set<String> = setOf(
        AUTH_DENIED,
        CAPABILITY_MISSING,
        COMMAND_TIMEOUT,
        SHELL_FAILED,
        UNSUPPORTED,
        PROTOCOL_VIOLATION,
    )
}

/**
 * 命令註冊表與命令參數／結果模型（對應 docs/PROTOCOL.md §7）。
 */
object CommandRegistry {
    const val VERSION: Int = PROTOCOL_REGISTRY_VERSION

    /** 執行高權限常駐 shell 指令 */
    const val SHELL_EXEC = "shell.exec"

    /** 設定行動網路偏好模式（4g / auto） */
    const val NETWORK_SET_MODE = "network.setMode"

    /** 開啟勿擾模式（DND） */
    const val DND_ENABLE = "dnd.enable"

    /** 關閉勿擾模式（還原快照） */
    const val DND_DISABLE = "dnd.disable"

    /** 凍結指定套件（pm suspend） */
    const val APP_FREEZE = "app.freeze"

    /** 解凍指定套件（pm unsuspend） */
    const val APP_UNFREEZE = "app.unfreeze"

    /** 擷取裝置行程記憶體快照 */
    const val PROC_SNAPSHOT = "proc.snapshot"

    /** 強制停止指定套件（am force-stop） */
    const val APP_FORCE_STOP = "app.forceStop"

    /** 查詢指定套件 AppOps 權限狀態 */
    const val APPOPS_QUERY = "appops.query"

    /** 設定指定套件 AppOps 權限模式 */
    const val APPOPS_SET = "appops.set"

    /** 本版本支援的已註冊命令集合 */
    val REGISTERED_COMMANDS: Set<String> = setOf(
        SHELL_EXEC,
        NETWORK_SET_MODE,
        DND_ENABLE,
        DND_DISABLE,
        APP_FREEZE,
        APP_UNFREEZE,
        PROC_SNAPSHOT,
        APP_FORCE_STOP,
        APPOPS_QUERY,
        APPOPS_SET,
    )

    /** 預設命令逾時時間（毫秒） */
    const val DEFAULT_TIMEOUT_MS: Int = 15_000

    /** 檢查命令是否位於白名單註冊表中 */
    fun isRegistered(cmd: String): Boolean = cmd in REGISTERED_COMMANDS
}

/**
 * `shell.exec` 命令的 args 模型。
 */
@Serializable
data class ShellExecArgs(
    val command: String,
    val timeoutMs: Int? = null,
)

/**
 * `shell.exec` 命令的回傳 data 模型。
 */
@Serializable
data class ShellExecResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
)

/**
 * `network.setMode` 命令的 args 模型（preferred: `"4g"` 或 `"auto"`）。
 */
@Serializable
data class NetworkSetModeArgs(
    val preferred: String,
)

/**
 * `network.setMode` 命令的回傳 data 模型。
 */
@Serializable
data class NetworkSetModeResult(
    val applied: Boolean,
    val actualGen: String,
    val snapshotValue: String? = null,
)

/**
 * 單一套件名稱 args 模型（供 `app.freeze`、`app.unfreeze`、`app.forceStop`、`appops.query` 共用）。
 */
@Serializable
data class AppPackageArgs(
    val packageName: String,
)

/**
 * `dnd.enable` / `dnd.disable` 命令的回傳 data 模型。
 */
@Serializable
data class DndResult(
    val previousMode: String? = null,
)

/**
 * `proc.snapshot` 命令的 args 模型。
 */
@Serializable
data class ProcSnapshotArgs(
    val scope: String = "meminfo",
)

/**
 * 單一行程記憶體使用項目（單位 MB）。
 */
@Serializable
data class ProcessMemoryEntry(
    val packageName: String,
    val pid: Int,
    val rssMb: Double,
    val pssMb: Double,
)

/**
 * `proc.snapshot` 命令的回傳 data 模型。
 */
@Serializable
data class ProcSnapshotResult(
    val scope: String,
    val processes: List<ProcessMemoryEntry>,
)

/**
 * 單一 AppOps 條目。
 */
@Serializable
data class AppOpEntry(
    val op: String,
    val mode: String,
)

/**
 * `appops.query` 命令的回傳 data 模型。
 */
@Serializable
data class AppOpsQueryResult(
    val packageName: String,
    val ops: List<AppOpEntry>,
)

/**
 * `appops.set` 命令的 args 模型。
 */
@Serializable
data class AppOpsSetArgs(
    val packageName: String,
    val op: String,
    val mode: String,
)
