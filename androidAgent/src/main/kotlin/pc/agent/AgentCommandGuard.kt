package pc.agent

/**
 * Agent 端縱深防禦：即使繞過 desktop:core 直接注入危險指令，Agent 收到後亦拒絕透過 AIDL 執行。
 */
internal object AgentCommandGuard {

    private val separatorRegex = Regex("[;&|\\n`]+|\\$\\(")
    private val whitespaceRegex = Regex("\\s+")
    private val rmDangerousRegex = Regex(
        """^rm\s+.*(-[a-z]*r[a-z]*f|-[a-z]*f[a-z]*r|--recursive.*--force|--force.*--recursive|-[a-z]*r\s+-[a-z]*f|-[a-z]*f\s+-[a-z]*r)\s+(/(\*)?|/system\b|/data\b|/vendor\b|/boot\b|/dev\b)""",
        RegexOption.IGNORE_CASE,
    )
    private val dangerousPatterns = listOf(
        Regex("""\b(mkfs(\.\w+)?|mke2fs|newfs|format)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(reboot\s+(recovery|bootloader|-p)|fastboot|recovery)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(shutdown|poweroff|halt|svc\s+power\s+shutdown)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bbrick\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(killall|pkill|kill)\b.*\bsystem_server\b""", RegexOption.IGNORE_CASE),
        Regex("""\bmount\b.*remount.*\brw\b.*/system\b""", RegexOption.IGNORE_CASE),
        Regex("""(>|\btee\b|\bcp\b|\bmv\b|\bdd\b.*\bof=|\bchmod\b|\bchown\b).*/system(/|\b)""", RegexOption.IGNORE_CASE),
        Regex("""\bdd\b.*\bof=/dev/block/""", RegexOption.IGNORE_CASE),
    )

    fun isBlocked(command: String): Boolean {
        val normalized = command
            .replace("\"", "")
            .replace("'", "")
            .replace("\\", "")
            .trim()
        if (normalized.isEmpty()) return false

        val segments = normalized.split(separatorRegex)
            .map { it.trim().replace(whitespaceRegex, " ") }
            .filter { it.isNotEmpty() }

        for (segment in segments) {
            if (rmDangerousRegex.containsMatchIn(segment)) return true
            if (dangerousPatterns.any { it.containsMatchIn(segment) }) return true
        }
        return false
    }
}
