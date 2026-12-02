package pc.agent

import pc.shared.protocol.PowerFieldAvailability
import pc.shared.protocol.PowerSnapshotResult
import pc.shared.protocol.WakelockEntry

/**
 * 純函數 `dumpsys power` 與可選 `dumpsys batterystats --charged` 解析器：
 * - 支援多版本 Android `Wake Locks:` 區段格式（新版含 `ACQ=-1m23s` 與 `pkg=`；舊版僅含 `uid=`/`pid=` 或 `held=`）
 * - 解析不到的欄位一律回傳 `null` 並以 [PowerFieldAvailability] 誠實標記，絕不造假數字
 */
object WakelockParser {

    private val WAKEFULNESS_REGEX = Regex("""mWakefulness=(\w+)""")
    private val WAKELOCK_SECTION_REGEX = Regex("""Wake Locks:\s*size=(\d+)""")
    private val WAKELOCK_LINE_REGEX = Regex("""^([A-Z_]+_WAKE_LOCK|DOZE_WAKE_LOCK|DRAW_WAKE_LOCK)\s+'([^']*)'(.*)$""")
    private val UID_REGEX = Regex("""uid=(\d+)""")
    private val PID_REGEX = Regex("""pid=(\d+)""")
    private val PKG_REGEX = Regex("""pkg=([a-zA-Z0-9._]+)""")
    private val ACQ_REGEX = Regex("""ACQ=([+-]?(?:\d+d)?(?:\d+h)?(?:\d+m)?(?:\d+s)?(?:\d+ms)?)""")
    private val HELD_MS_REGEX = Regex("""held=(\d+)ms""")
    private val WAKEUP_COUNT_REGEX = Regex("""Wake lock\s+([^\s:]+).*?\((\d+)\s+times\)""")
    private val TOTAL_WAKEUPS_REGEX = Regex("""Total wakeup alarms:\s*(\d+)""", RegexOption.IGNORE_CASE)

    fun parse(
        dumpsysPowerOutput: String,
        batteryStatsOutput: String? = null,
    ): PowerSnapshotResult {
        val wakefulness = WAKEFULNESS_REGEX.find(dumpsysPowerOutput)?.groupValues?.getOrNull(1)
        val hasWakeLocksSection = WAKELOCK_SECTION_REGEX.containsMatchIn(dumpsysPowerOutput)

        val rawEntries = mutableListOf<WakelockEntry>()
        var inWakeLocks = false
        for (rawLine in dumpsysPowerOutput.lines()) {
            val trimmed = rawLine.trim()
            if (WAKELOCK_SECTION_REGEX.containsMatchIn(trimmed)) {
                inWakeLocks = true
                continue
            }
            if (inWakeLocks) {
                if (trimmed.isEmpty() || (!rawLine.startsWith(" ") && !rawLine.startsWith("\t"))) {
                    inWakeLocks = false
                    continue
                }
                val match = WAKELOCK_LINE_REGEX.matchEntire(trimmed) ?: continue
                val type = match.groupValues[1]
                val tag = match.groupValues[2]
                val rest = match.groupValues[3]

                val uid = UID_REGEX.find(rest)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val pid = PID_REGEX.find(rest)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val pkg = PKG_REGEX.find(rest)?.groupValues?.getOrNull(1)
                val heldMs = HELD_MS_REGEX.find(rest)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: ACQ_REGEX.find(rest)?.groupValues?.getOrNull(1)?.let { parseDurationMs(it) }

                rawEntries.add(
                    WakelockEntry(
                        tag = tag,
                        type = type,
                        uid = uid,
                        pid = pid,
                        packageName = pkg,
                        heldMs = heldMs,
                        wakeupCount = null,
                    ),
                )
            }
        }

        // 解析可選的 batterystats 喚醒次數
        val wakeupsByTag = LinkedHashMap<String, Int>()
        var totalWakeups: Int? = null
        var hasBatteryStatsWakeups = false
        if (!batteryStatsOutput.isNullOrBlank()) {
            totalWakeups = TOTAL_WAKEUPS_REGEX.find(batteryStatsOutput)?.groupValues?.getOrNull(1)?.toIntOrNull()
            for (line in batteryStatsOutput.lines()) {
                val m = WAKEUP_COUNT_REGEX.find(line)
                if (m != null) {
                    val tag = m.groupValues[1].trim('\'', '"')
                    val count = m.groupValues[2].toIntOrNull()
                    if (count != null) {
                        wakeupsByTag[tag] = (wakeupsByTag[tag] ?: 0) + count
                    }
                }
            }
            hasBatteryStatsWakeups = totalWakeups != null || wakeupsByTag.isNotEmpty()
        }

        val mergedEntries = rawEntries.map { entry ->
            val count = wakeupsByTag[entry.tag]
            if (count != null) entry.copy(wakeupCount = count) else entry
        }

        val hasHeldDuration = mergedEntries.any { it.heldMs != null }

        return PowerSnapshotResult(
            scope = "power",
            wakefulness = wakefulness,
            wakelocks = mergedEntries.sortedByDescending { it.heldMs ?: -1L },
            totalWakeups = totalWakeups,
            availability = PowerFieldAvailability(
                wakefulness = wakefulness != null,
                wakeLocks = hasWakeLocksSection,
                heldDuration = hasHeldDuration,
                batteryStatsWakeups = hasBatteryStatsWakeups,
            ),
        )
    }

    /**
     * 解析 Android `dumpsys` 時間區間字串（例如 `-1h2m3s450ms`、`45s120ms`、`250ms`）為毫秒；
     * 無法解析時回傳 `null`（絕不造假為 0）。
     */
    fun parseDurationMs(token: String): Long? {
        val clean = token.trim().removePrefix("-").removePrefix("+")
        if (clean.isEmpty()) return null
        val regex = Regex("""(\d+)(ms|d|h|m|s)""")
        val matches = regex.findAll(clean).toList()
        if (matches.isEmpty()) return null
        var total = 0L
        for (m in matches) {
            val value = m.groupValues[1].toLongOrNull() ?: return null
            total += when (m.groupValues[2]) {
                "d" -> value * 86_400_000L
                "h" -> value * 3_600_000L
                "m" -> value * 60_000L
                "s" -> value * 1_000L
                "ms" -> value
                else -> 0L
            }
        }
        return total
    }
}
