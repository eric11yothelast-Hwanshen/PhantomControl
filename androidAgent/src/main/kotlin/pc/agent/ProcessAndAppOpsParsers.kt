package pc.agent

import pc.shared.protocol.AppOpEntry
import pc.shared.protocol.ProcessMemoryEntry
import kotlin.math.roundToInt

/**
 * `dumpsys meminfo --checkin` 與 `appops get <pkg>` 輸出解析器（純函數，供單元測試以 fixture 驗證）。
 */
object ProcessAndAppOpsParsers {

    private val UID_MODE_PREFIX_REGEX = Regex("""^uid\s+mode:\s*""", RegexOption.IGNORE_CASE)
    private val APPOPS_LINE_REGEX = Regex("""^([A-Z0-9_]+)\s*:\s*([a-zA-Z_]+)\b""")

    /**
     * 解析 `dumpsys meminfo --checkin` 輸出為行程記憶體清單，依 `rssMb` 降冪排序。
     * 支援標準 checkin CSV 格式：`proc,<type>,<name>,<pid>,<pssKb>,<swapPssKb>,<rssKb>,...`
     */
    fun parseMeminfoCheckin(output: String): List<ProcessMemoryEntry> {
        val entries = mutableListOf<ProcessMemoryEntry>()
        for (rawLine in output.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("proc,")) continue
            val cols = line.split(",")
            if (cols.size < 5) continue
            val name = cols[2].trim()
            val pid = cols[3].trim().toIntOrNull() ?: continue
            val pssKb = cols[4].trim().toLongOrNull() ?: 0L
            // 第 6 欄為 swapPssKb，第 7 欄（index 6）為 rssKb；若較舊版本無 rssKb 欄位則退回 pssKb
            val rssKb = cols.getOrNull(6)?.trim()?.toLongOrNull() ?: pssKb
            if (name.isBlank()) continue
            entries += ProcessMemoryEntry(
                packageName = name,
                pid = pid,
                rssMb = kbToMbRounded(rssKb),
                pssMb = kbToMbRounded(pssKb),
            )
        }
        return entries.sortedWith(
            compareByDescending<ProcessMemoryEntry> { it.rssMb }
                .thenByDescending { it.pssMb }
                .thenBy { it.pid },
        )
    }

    /**
     * 解析 `appops get <pkg>` 輸出為 `op -> mode` 清單。
     */
    fun parseAppOpsGet(output: String): List<AppOpEntry> {
        val seen = LinkedHashMap<String, String>()
        for (rawLine in output.lineSequence()) {
            val line = rawLine.trim().replaceFirst(UID_MODE_PREFIX_REGEX, "")
            if (line.isEmpty() || line.equals("No operations.", ignoreCase = true)) continue
            val match = APPOPS_LINE_REGEX.find(line) ?: continue
            val op = match.groupValues[1]
            val mode = match.groupValues[2].lowercase()
            seen[op] = mode
        }
        return seen.entries.map { (op, mode) -> AppOpEntry(op = op, mode = mode) }
    }

    private fun kbToMbRounded(kb: Long): Double {
        val mb = kb.toDouble() / 1024.0
        return (mb * 10.0).roundToInt() / 10.0
    }
}
