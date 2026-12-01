package pc.shared.protocol

import kotlinx.serialization.Serializable

/**
 * 通訊協議主版本（不相容變更才遞增）。
 */
const val PROTOCOL_VERSION: Int = 1

/**
 * 命令註冊表版本（向後相容新增命令/欄位時遞增）。
 */
const val PROTOCOL_REGISTRY_VERSION: Int = 1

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

    /** 本版本支援的已註冊命令集合 */
    val REGISTERED_COMMANDS: Set<String> = setOf(
        SHELL_EXEC,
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
