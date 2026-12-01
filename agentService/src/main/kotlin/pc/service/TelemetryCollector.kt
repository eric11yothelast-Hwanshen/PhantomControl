package pc.service

import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * `/proc/stat` 單顆核心時間片快照。
 */
data class CpuTimes(
    val user: Long,
    val nice: Long,
    val system: Long,
    val idle: Long,
    val iowait: Long,
    val irq: Long,
    val softirq: Long,
    val steal: Long,
) {
    val idleTotal: Long get() = idle + iowait
    val total: Long get() = user + nice + system + idle + iowait + irq + softirq + steal
}

/**
 * 硬體遙測採集器（於 `agentService` UID 2000 進程執行）。
 * 支援可注入 [sysRoot]、[shellRunner] 與 [sleepFn]，以便於 JVM 單元測試中使用 fixture 檔案樹完整驗證。
 */
class TelemetryCollector(
    private val sysRoot: File = File("/"),
    private val shellRunner: (String) -> String = { "" },
    private val sleepFn: (Long) -> Unit = { ms -> if (ms > 0L) Thread.sleep(ms) },
    private val cpuSampleDelayMs: Long = DEFAULT_CPU_SAMPLE_DELAY_MS,
) {

    /**
     * 採集完整單幀硬體遙測：CPU 各核心頻率與負載、GPU（無節點降級 null）、電池、記憶體與網路類型。
     */
    fun collect(): TelemetryResult {
        val procStatFile = File(sysRoot, "proc/stat")
        val beforeStat = readTextOrNull(procStatFile)?.let(::parseProcStat).orEmpty()
        if (beforeStat.isNotEmpty() && cpuSampleDelayMs > 0L) {
            sleepFn(cpuSampleDelayMs)
        }
        val afterStat = readTextOrNull(procStatFile)?.let(::parseProcStat).orEmpty()

        val cpuCores = collectCpuCores(beforeStat, afterStat)
        val gpu = collectGpu()
        val battery = collectBattery()
        val mem = collectMemory()
        val (netType, cellularGen) = collectNetwork()

        return TelemetryResult(
            cpuCores = cpuCores.toTypedArray(),
            gpu = gpu,
            battery = battery,
            mem = mem,
            netType = netType,
            cellularGen = cellularGen,
        )
    }

    internal fun collectCpuCores(
        beforeStat: Map<Int, CpuTimes>,
        afterStat: Map<Int, CpuTimes>,
    ): List<CpuCore> {
        val cpuDir = File(sysRoot, "sys/devices/system/cpu")
        val coreDirs = cpuDir.listFiles()
            ?.mapNotNull { dir ->
                val match = CPU_DIR_REGEX.matchEntire(dir.name) ?: return@mapNotNull null
                val coreIdx = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                coreIdx to dir
            }
            ?.sortedBy { it.first }
            .orEmpty()

        if (coreDirs.isNotEmpty()) {
            return coreDirs.map { (coreIdx, dir) ->
                val freqDir = File(dir, "cpufreq")
                val curFreq = readIntOrNull(File(freqDir, "scaling_cur_freq"))
                    ?: readIntOrNull(File(freqDir, "cpuinfo_cur_freq"))
                    ?: 0
                val minFreq = readIntOrNull(File(freqDir, "cpuinfo_min_freq")) ?: 0
                val maxFreq = readIntOrNull(File(freqDir, "cpuinfo_max_freq")) ?: 0
                val load = computeCoreLoadPct(beforeStat[coreIdx], afterStat[coreIdx])
                CpuCore(
                    core = coreIdx,
                    freqKHz = curFreq,
                    loadPct = load,
                    minFreqKHz = minFreq,
                    maxFreqKHz = maxFreq,
                )
            }
        }

        // 若無 cpufreq 目錄，仍依 /proc/stat 核心索引回傳負載（頻率為 0）
        val statCores = (beforeStat.keys + afterStat.keys).sorted()
        return statCores.map { coreIdx ->
            CpuCore(
                core = coreIdx,
                freqKHz = 0,
                loadPct = computeCoreLoadPct(beforeStat[coreIdx], afterStat[coreIdx]),
            )
        }
    }

    /**
     * GPU 節點適配表：Adreno → Mali → 通用 devfreq 掃描 fallback；皆不可讀時回傳 null，絕不閃退。
     */
    internal fun collectGpu(): GpuInfo? = runCatching {
        // 1. Adreno (Qualcomm Snapdragon)
        val kgslDir = File(sysRoot, "sys/class/kgsl/kgsl-3d0")
        val adrenoFreqRaw = readLongOrNull(File(kgslDir, "gpuclk"))
            ?: readLongOrNull(File(kgslDir, "devfreq/cur_freq"))
        if (adrenoFreqRaw != null) {
            val freqKHz = normalizeFreqToKHz(adrenoFreqRaw)
            val loadPct = parseAdrenoBusy(readTextOrNull(File(kgslDir, "gpubusy")))
                ?: parsePercentText(readTextOrNull(File(kgslDir, "gpu_busy_percentage")))
            return@runCatching GpuInfo(freqKHz = freqKHz, loadPct = loadPct)
        }

        // 2. Mali (MediaTek / Exynos / Tensor)
        val maliDevfreqParent = File(sysRoot, "sys/class/misc/mali0/device/devfreq")
        val maliNode = maliDevfreqParent.listFiles()
            ?.firstOrNull { it.isDirectory && File(it, "cur_freq").exists() }
        if (maliNode != null) {
            val freqRaw = readLongOrNull(File(maliNode, "cur_freq"))
            if (freqRaw != null) {
                val loadPct = parsePercentText(readTextOrNull(File(maliNode, "load")))
                    ?: parsePercentText(readTextOrNull(File(maliNode, "utilization")))
                return@runCatching GpuInfo(
                    freqKHz = normalizeFreqToKHz(freqRaw),
                    loadPct = loadPct,
                )
            }
        }

        // 3. 通用 devfreq fallback
        val devfreqDir = File(sysRoot, "sys/class/devfreq")
        val genericNode = devfreqDir.listFiles()
            ?.sortedBy { it.name }
            ?.firstOrNull { dir ->
                dir.isDirectory &&
                    GPU_DEVFREQ_KEYWORDS.any { kw -> dir.name.lowercase().contains(kw) } &&
                    File(dir, "cur_freq").exists()
            }
        if (genericNode != null) {
            val freqRaw = readLongOrNull(File(genericNode, "cur_freq"))
            if (freqRaw != null) {
                val loadPct = parsePercentText(readTextOrNull(File(genericNode, "load")))
                    ?: parsePercentText(readTextOrNull(File(genericNode, "utilization")))
                return@runCatching GpuInfo(
                    freqKHz = normalizeFreqToKHz(freqRaw),
                    loadPct = loadPct,
                )
            }
        }

        null
    }.getOrNull()

    internal fun collectBattery(): BatteryInfo {
        val dumpsysBattery = runCatching { shellRunner("dumpsys battery") }.getOrDefault("")
        val currentNowRaw = readTextOrNull(File(sysRoot, "sys/class/power_supply/battery/current_now"))
        return parseDumpsysBattery(
            dumpsysBattery = dumpsysBattery,
            currentNowRaw = currentNowRaw,
        )
    }

    internal fun collectMemory(): MemInfo {
        val raw = readTextOrNull(File(sysRoot, "proc/meminfo")).orEmpty()
        return parseMemInfo(raw)
    }

    internal fun collectNetwork(): Pair<String, String?> {
        val dumpsys = runCatching { shellRunner("dumpsys connectivity") }.getOrDefault("")
        if (dumpsys.isNotBlank()) {
            val parsed = parseNetworkType(dumpsys)
            if (parsed.first != "none") return parsed
        }
        // Fallback：檢查 /sys/class/net 介面狀態
        val netDir = File(sysRoot, "sys/class/net")
        val upIfaces = netDir.listFiles()
            ?.filter { readTextOrNull(File(it, "operstate"))?.trim()?.equals("up", ignoreCase = true) == true }
            ?.map { it.name.lowercase() }
            .orEmpty()
        return when {
            upIfaces.any { it.startsWith("wlan") || it.startsWith("wifi") } -> "wifi" to null
            upIfaces.any { it.startsWith("eth") } -> "ethernet" to null
            upIfaces.any { it.startsWith("rmnet") || it.startsWith("ccmni") || it.startsWith("wwan") } -> "cellular" to "unknown"
            else -> "none" to null
        }
    }

    private fun readTextOrNull(file: File): String? = runCatching {
        if (file.isFile && file.canRead()) file.readText() else null
    }.getOrNull()

    private fun readIntOrNull(file: File): Int? =
        readTextOrNull(file)?.trim()?.toIntOrNull()

    private fun readLongOrNull(file: File): Long? =
        readTextOrNull(file)?.trim()?.toLongOrNull()

    companion object {
        const val DEFAULT_CPU_SAMPLE_DELAY_MS: Long = 500L

        private val CPU_DIR_REGEX = Regex("^cpu(\\d+)$")
        private val GPU_DEVFREQ_KEYWORDS = listOf("gpu", "kgsl", "mali", "adreno", "gpufreq")

        /**
         * 解析 `/proc/stat` 各核心（`cpu0`, `cpu1`, ...）時間片。
         */
        fun parseProcStat(content: String): Map<Int, CpuTimes> {
            val result = LinkedHashMap<Int, CpuTimes>()
            for (line in content.lineSequence()) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("cpu")) continue
                val parts = trimmed.split(Regex("\\s+"))
                if (parts.size < 5) continue
                val label = parts[0]
                if (label == "cpu") continue
                val coreIdx = label.removePrefix("cpu").toIntOrNull() ?: continue
                val values = parts.drop(1).map { it.toLongOrNull() ?: 0L }
                result[coreIdx] = CpuTimes(
                    user = values.getOrElse(0) { 0L },
                    nice = values.getOrElse(1) { 0L },
                    system = values.getOrElse(2) { 0L },
                    idle = values.getOrElse(3) { 0L },
                    iowait = values.getOrElse(4) { 0L },
                    irq = values.getOrElse(5) { 0L },
                    softirq = values.getOrElse(6) { 0L },
                    steal = values.getOrElse(7) { 0L },
                )
            }
            return result
        }

        /**
         * 計算兩次 `/proc/stat` 取樣間的 CPU 負載百分比（0.0 ~ 100.0）。
         */
        fun computeCoreLoadPct(before: CpuTimes?, after: CpuTimes?): Double {
            if (before == null || after == null) return 0.0
            val deltaTotal = after.total - before.total
            if (deltaTotal <= 0L) return 0.0
            val deltaIdle = (after.idleTotal - before.idleTotal).coerceAtLeast(0L)
            val deltaActive = (deltaTotal - deltaIdle).coerceAtLeast(0L)
            val pct = (deltaActive.toDouble() / deltaTotal.toDouble()) * 100.0
            return (pct * 10.0).roundToInt() / 10.0
        }

        /**
         * 將頻率統一換算為 kHz（部分 GPU 節點回報 Hz，>= 10_000_000 視為 Hz 除以 1000）。
         */
        fun normalizeFreqToKHz(raw: Long): Int {
            if (raw <= 0L) return 0
            return if (raw >= 10_000_000L) (raw / 1_000L).toInt() else raw.toInt()
        }

        /**
         * 解析 Adreno `gpubusy`（格式：`<busy> <total>`）。
         */
        fun parseAdrenoBusy(raw: String?): Double? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.trim().split(Regex("\\s+"))
            if (parts.size < 2) return null
            val busy = parts[0].toLongOrNull() ?: return null
            val total = parts[1].toLongOrNull() ?: return null
            if (total <= 0L) return 0.0
            val pct = (busy.toDouble() / total.toDouble() * 100.0).coerceIn(0.0, 100.0)
            return (pct * 10.0).roundToInt() / 10.0
        }

        /**
         * 解析百分比文字（如 `"42 %"`、`"65%"`、`"38"`）。
         */
        fun parsePercentText(raw: String?): Double? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.trim().replace("%", "").trim().split(Regex("\\s+")).firstOrNull() ?: return null
            val value = cleaned.toDoubleOrNull() ?: return null
            return value.coerceIn(0.0, 100.0)
        }

        /**
         * 解析 `dumpsys battery` 與選填 `current_now` 節點。
         * 慣例：`tempDeciC` 為 0.1°C；`currentMa` 正=放電、負=充電。
         */
        fun parseDumpsysBattery(
            dumpsysBattery: String,
            currentNowRaw: String? = null,
        ): BatteryInfo {
            var tempDeciC = 0
            var voltageMv = 0
            var levelPct = 0
            var scale = 100
            var status = -1
            var acPowered = false
            var usbPowered = false
            var wirelessPowered = false
            var dumpsysCurrentRaw: Long? = null

            for (rawLine in dumpsysBattery.lineSequence()) {
                val line = rawLine.trim()
                val idx = line.indexOf(':')
                if (idx <= 0) continue
                val key = line.substring(0, idx).trim().lowercase()
                val value = line.substring(idx + 1).trim()
                when (key) {
                    "temperature" -> tempDeciC = value.toIntOrNull() ?: tempDeciC
                    "voltage" -> {
                        val v = value.toIntOrNull()
                        if (v != null) {
                            voltageMv = if (v > 100_000) v / 1000 else v
                        }
                    }
                    "level" -> levelPct = value.toIntOrNull() ?: levelPct
                    "scale" -> scale = value.toIntOrNull()?.takeIf { it > 0 } ?: scale
                    "status" -> status = value.toIntOrNull() ?: status
                    "ac powered" -> acPowered = value.equals("true", ignoreCase = true)
                    "usb powered" -> usbPowered = value.equals("true", ignoreCase = true)
                    "wireless powered" -> wirelessPowered = value.equals("true", ignoreCase = true)
                    "current now", "current_now" -> dumpsysCurrentRaw = value.toLongOrNull()
                }
            }

            val normalizedLevel = if (scale != 100 && scale > 0) {
                ((levelPct * 100.0) / scale).roundToInt().coerceIn(0, 100)
            } else {
                levelPct.coerceIn(0, 100)
            }

            // Android BatteryManager.BATTERY_STATUS_CHARGING = 2
            val charging = status == 2 || acPowered || usbPowered || wirelessPowered

            val rawCurrent = currentNowRaw?.trim()?.toLongOrNull() ?: dumpsysCurrentRaw ?: 0L
            val magnitudeMa = if (abs(rawCurrent) >= 10_000L) {
                (abs(rawCurrent) / 1000L).toInt()
            } else {
                abs(rawCurrent).toInt()
            }
            val signedCurrentMa = when {
                magnitudeMa == 0 -> 0
                charging -> -magnitudeMa
                else -> magnitudeMa
            }

            return BatteryInfo(
                tempDeciC = tempDeciC,
                currentMa = signedCurrentMa,
                voltageMv = voltageMv,
                levelPct = normalizedLevel,
                charging = charging,
            )
        }

        /**
         * 解析 `/proc/meminfo` 並換算為 MB。
         * 若無 `MemAvailable`，以 `MemFree + Buffers + Cached - KernelStack` 估算。
         */
        fun parseMemInfo(content: String): MemInfo {
            val valuesKb = HashMap<String, Long>()
            for (line in content.lineSequence()) {
                val idx = line.indexOf(':')
                if (idx <= 0) continue
                val key = line.substring(0, idx).trim()
                val numToken = line.substring(idx + 1).trim().split(Regex("\\s+")).firstOrNull()
                val kb = numToken?.toLongOrNull() ?: continue
                valuesKb[key] = kb
            }

            val totalKb = valuesKb["MemTotal"] ?: 0L
            val availableKb = valuesKb["MemAvailable"] ?: run {
                val free = valuesKb["MemFree"] ?: 0L
                val buffers = valuesKb["Buffers"] ?: 0L
                val cached = valuesKb["Cached"] ?: 0L
                val kernelStack = valuesKb["KernelStack"] ?: 0L
                (free + buffers + cached - kernelStack).coerceAtLeast(0L)
            }

            val totalMb = (totalKb / 1024L).toInt().coerceAtLeast(0)
            val availableMb = (availableKb / 1024L).toInt().coerceIn(0, totalMb.coerceAtLeast(0))
            return MemInfo(totalMb = totalMb, availableMb = availableMb)
        }

        /**
         * 解析 `dumpsys connectivity` 輸出，判斷目前網路類型（wifi / cellular / ethernet / none）與蜂巢世代（4g / 5g / unknown）。
         */
        fun parseNetworkType(dumpsysConnectivity: String): Pair<String, String?> {
            val lower = dumpsysConnectivity.lowercase()
            val activeLines = lower.lineSequence()
                .filter { it.contains("active") || it.contains("connected") || it.contains("transports:") }
                .joinToString("\n")
            val text = activeLines.ifBlank { lower }

            return when {
                text.contains("transports: wifi") || text.contains("type: wifi") -> "wifi" to null
                text.contains("transports: ethernet") || text.contains("type: ethernet") -> "ethernet" to null
                text.contains("transports: cellular") || text.contains("type: mobile") -> {
                    val gen = when {
                        text.contains("nr_nsa") || text.contains("nr_sa") || text.contains("5g") || text.contains("subtype: nr") -> "5g"
                        text.contains("lte") || text.contains("4g") -> "4g"
                        else -> "unknown"
                    }
                    "cellular" to gen
                }
                else -> "none" to null
            }
        }
    }
}
