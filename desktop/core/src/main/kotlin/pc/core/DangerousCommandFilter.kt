package pc.core

/**
 * 危險指令檢查結果。
 */
data class CommandFilterDecision(
    val allowed: Boolean,
    val matchedRule: String? = null,
    val reason: String? = null,
)

/**
 * 危險 Shell 指令黑名單過濾器（鐵律③）：
 * 所有進入 `shell.exec` 與 HTTP `/api/devices/{id}/shell` 的指令必須先通過本過濾器。
 * 會先正規化引號、跳脫字元、多餘空白與多段指令分隔符（`;`、`&&`、`||`、`|`、換行、反引號、`$(...)`），
 * 防止透過 `rm -rf  /`、`'rm' "-rf" /`、`r\m -r -f /` 等繞道變體規避。
 */
class DangerousCommandFilter(
    private val logger: (String) -> Unit = { System.err.println("[DangerousCommandFilter] $it") },
) {
    private data class Rule(
        val name: String,
        val regex: Regex,
        val description: String,
    )

    private val separatorRegex = Regex("[;&|\\n`]+|\\$\\(")
    private val whitespaceRegex = Regex("\\s+")

    private val rules: List<Rule> = listOf(
        Rule(
            name = "rm_root_or_system",
            regex = Regex(
                """^rm\s+(?:-[a-z0-9-]+\s+)*(?:-[a-z]*r[a-z]*f|-[a-z]*f[a-z]*r|--recursive\s+(?:-[a-z0-9-]+\s+)*--force|--force\s+(?:-[a-z0-9-]+\s+)*--recursive|-[a-z]*r\s+(?:-[a-z0-9-]+\s+)*-[a-z]*f|-[a-z]*f\s+(?:-[a-z0-9-]+\s+)*-[a-z]*r)(?:\s+-[a-z0-9-]+)*\s+(/(\*)?(?:\s|$)|/system(?:/|\s|$)|/data(?:/|\s|$)|/vendor(?:/|\s|$)|/boot(?:/|\s|$)|/dev(?:/|\s|$)|/proc(?:/|\s|$))""",
                RegexOption.IGNORE_CASE,
            ),
            description = "禁止遞迴強制刪除根目錄或系統核心分割區",
        ),
        Rule(
            name = "format_filesystem",
            regex = Regex("""\b(mkfs(\.\w+)?|mke2fs|newfs|format)\b""", RegexOption.IGNORE_CASE),
            description = "禁止格式化分割區或檔案系統",
        ),
        Rule(
            name = "recovery_or_bootloader",
            regex = Regex("""\b(reboot\s+(recovery|bootloader)|fastboot|recovery)\b""", RegexOption.IGNORE_CASE),
            description = "禁止重啟進入 recovery／bootloader 或執行 fastboot",
        ),
        Rule(
            name = "shutdown_device",
            regex = Regex("""\b(shutdown|poweroff|halt|svc\s+power\s+shutdown|reboot\s+-p)\b""", RegexOption.IGNORE_CASE),
            description = "禁止關機或切斷裝置電源",
        ),
        Rule(
            name = "brick_or_raw_block_write",
            regex = Regex("""\bbrick\b|\bdd\b.*\bof=/dev/block/""", RegexOption.IGNORE_CASE),
            description = "禁止變磚指令或直接覆寫底層區塊裝置",
        ),
        Rule(
            name = "kill_system_server",
            regex = Regex("""\b(killall|pkill|kill)\b.*\bsystem_server\b""", RegexOption.IGNORE_CASE),
            description = "禁止終止 system_server 核心服務",
        ),
        Rule(
            name = "remount_system_rw",
            regex = Regex("""\bmount\b.*\bremount\b.*\brw\b.*/system\b""", RegexOption.IGNORE_CASE),
            description = "禁止將 /system 分割區重新掛載為可讀寫",
        ),
        Rule(
            name = "write_system_partition",
            regex = Regex(
                """(>>?|\btee\b|\bcp\b|\bmv\b|\bdd\b.*\bof=|\bchmod\b|\bchown\b|\bln\b|\btouch\b).*/system(?:/|\s|$)""",
                RegexOption.IGNORE_CASE,
            ),
            description = "禁止寫入或修改 /system 分割區",
        ),
    )

    /**
     * 檢查指令是否安全；若命中黑名單即記錄日誌並回傳 `allowed = false`。
     */
    fun check(command: String): CommandFilterDecision {
        val normalized = normalizeCommand(command)
        if (normalized.isEmpty()) {
            return CommandFilterDecision(allowed = true)
        }

        val segments = normalized.split(separatorRegex)
            .map { it.trim().replace(whitespaceRegex, " ") }
            .filter { it.isNotEmpty() }

        for (segment in segments) {
            for (rule in rules) {
                if (rule.regex.containsMatchIn(segment)) {
                    logger("攔截危險指令（rule=${rule.name}）：$command")
                    return CommandFilterDecision(
                        allowed = false,
                        matchedRule = rule.name,
                        reason = "安全原則攔截（${rule.name}）：${rule.description}",
                    )
                }
            }
        }
        return CommandFilterDecision(allowed = true)
    }

    internal fun normalizeCommand(command: String): String = command
        .replace("\"", "")
        .replace("'", "")
        .replace("\\", "")
        .trim()
}
