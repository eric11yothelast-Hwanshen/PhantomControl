package pc.service

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TelemetryCollectorTest {

    private fun writeFile(root: File, relativePath: String, content: String) {
        val file = File(root, relativePath)
        file.parentFile?.mkdirs()
        file.writeText(content)
    }

    @Test
    fun procStatDeltaComputesPerCoreLoadCorrectly() {
        val beforeRaw = """
            cpu  1000 100 500 5000 200 0 0 0 0 0
            cpu0 200 0 100 700 0 0 0 0 0 0
            cpu1 500 0 500 0 0 0 0 0 0 0
        """.trimIndent()
        val afterRaw = """
            cpu  1500 100 700 5500 200 0 0 0 0 0
            cpu0 250 0 150 800 0 0 0 0 0 0
            cpu1 550 0 550 0 0 0 0 0 0 0
        """.trimIndent()

        val before = TelemetryCollector.parseProcStat(beforeRaw)
        val after = TelemetryCollector.parseProcStat(afterRaw)

        // cpu0: deltaTotal = 200, deltaIdle = 100 -> 50.0%
        assertEquals(50.0, TelemetryCollector.computeCoreLoadPct(before[0], after[0]))
        // cpu1: deltaTotal = 100, deltaIdle = 0 -> 100.0%
        assertEquals(100.0, TelemetryCollector.computeCoreLoadPct(before[1], after[1]))
        // zero delta -> 0.0%
        assertEquals(0.0, TelemetryCollector.computeCoreLoadPct(before[0], before[0]))
    }

    @Test
    fun gpuAdapterHandlesAdrenoMaliGenericAndMissingNodes() {
        val tempRoot = Files.createTempDirectory("pc-gpu-test").toFile()
        try {
            // 1. 無任何 GPU 節點：回傳 null 且不 crash
            val emptyCollector = TelemetryCollector(sysRoot = tempRoot, cpuSampleDelayMs = 0L)
            assertNull(emptyCollector.collectGpu())

            // 2. Adreno fixture (Hz -> kHz + gpubusy)
            val adrenoRoot = File(tempRoot, "adreno")
            writeFile(adrenoRoot, "sys/class/kgsl/kgsl-3d0/gpuclk", "680000000\n")
            writeFile(adrenoRoot, "sys/class/kgsl/kgsl-3d0/gpubusy", "450 1000\n")
            val adrenoGpu = TelemetryCollector(sysRoot = adrenoRoot, cpuSampleDelayMs = 0L).collectGpu()
            assertNotNull(adrenoGpu)
            assertEquals(680_000, adrenoGpu.freqKHz)
            assertEquals(45.0, adrenoGpu.loadPct)

            // 3. Mali fixture
            val maliRoot = File(tempRoot, "mali")
            writeFile(maliRoot, "sys/class/misc/mali0/device/devfreq/13000000.mali/cur_freq", "850000000\n")
            writeFile(maliRoot, "sys/class/misc/mali0/device/devfreq/13000000.mali/utilization", "62%\n")
            val maliGpu = TelemetryCollector(sysRoot = maliRoot, cpuSampleDelayMs = 0L).collectGpu()
            assertNotNull(maliGpu)
            assertEquals(850_000, maliGpu.freqKHz)
            assertEquals(62.0, maliGpu.loadPct)

            // 4. 通用 devfreq fallback fixture
            val genericRoot = File(tempRoot, "generic")
            writeFile(genericRoot, "sys/class/devfreq/soc-gpufreq/cur_freq", "520000\n")
            writeFile(genericRoot, "sys/class/devfreq/soc-gpufreq/load", "28\n")
            val genericGpu = TelemetryCollector(sysRoot = genericRoot, cpuSampleDelayMs = 0L).collectGpu()
            assertNotNull(genericGpu)
            assertEquals(520_000, genericGpu.freqKHz)
            assertEquals(28.0, genericGpu.loadPct)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun dumpsysBatteryParsesDischargingAndChargingConventions() {
        val dischargingDump = """
            Current Battery Service state:
              AC powered: false
              USB powered: false
              Wireless powered: false
              status: 3
              level: 78
              scale: 100
              voltage: 3985
              temperature: 362
        """.trimIndent()

        val discharging = TelemetryCollector.parseDumpsysBattery(
            dumpsysBattery = dischargingDump,
            currentNowRaw = "420000", // 420 mA (uA -> mA)
        )
        assertEquals(362, discharging.tempDeciC)
        assertEquals(420, discharging.currentMa) // 正 = 放電
        assertEquals(3985, discharging.voltageMv)
        assertEquals(78, discharging.levelPct)
        assertFalse(discharging.charging)

        val chargingDump = """
            Current Battery Service state:
              AC powered: true
              status: 2
              level: 45
              scale: 100
              voltage: 4210000
              temperature: 395
        """.trimIndent()

        val charging = TelemetryCollector.parseDumpsysBattery(
            dumpsysBattery = chargingDump,
            currentNowRaw = "1850000",
        )
        assertEquals(395, charging.tempDeciC)
        assertEquals(-1850, charging.currentMa) // 負 = 充電
        assertEquals(4210, charging.voltageMv)
        assertEquals(45, charging.levelPct)
        assertTrue(charging.charging)
    }

    @Test
    fun memInfoParsesAvailableAndFallbackFields() {
        val standardMem = """
            MemTotal:       12288000 kB
            MemFree:         2048000 kB
            MemAvailable:    6144000 kB
            Buffers:          200000 kB
            Cached:          3000000 kB
        """.trimIndent()
        val parsed = TelemetryCollector.parseMemInfo(standardMem)
        assertEquals(12000, parsed.totalMb)
        assertEquals(6000, parsed.availableMb)

        val fallbackMem = """
            MemTotal:        8192000 kB
            MemFree:         1024000 kB
            Buffers:          512000 kB
            Cached:          1536000 kB
            KernelStack:       16384 kB
        """.trimIndent()
        val parsedFallback = TelemetryCollector.parseMemInfo(fallbackMem)
        assertEquals(8000, parsedFallback.totalMb)
        assertEquals((1024000 + 512000 + 1536000 - 16384) / 1024, parsedFallback.availableMb)
    }

    @Test
    fun fullCollectReadsFixtureTreeWithoutCrash() {
        val root = Files.createTempDirectory("pc-telemetry-full").toFile()
        try {
            writeFile(root, "sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq", "1800000\n")
            writeFile(root, "sys/devices/system/cpu/cpu1/cpufreq/scaling_cur_freq", "2400000\n")
            writeFile(root, "proc/stat", "cpu0 100 0 50 850 0 0 0 0\ncpu1 200 0 100 700 0 0 0 0\n")
            writeFile(root, "proc/meminfo", "MemTotal: 8192000 kB\nMemAvailable: 4096000 kB\n")
            writeFile(root, "sys/class/power_supply/battery/current_now", "350000\n")

            val collector = TelemetryCollector(
                sysRoot = root,
                shellRunner = { cmd ->
                    when {
                        cmd.contains("battery") -> "level: 88\nscale: 100\nvoltage: 4100\ntemperature: 320\nstatus: 3\n"
                        cmd.contains("connectivity") -> "Active default network: 101 Transports: WIFI"
                        else -> ""
                    }
                },
                cpuSampleDelayMs = 0L,
            )

            val result = collector.collect()
            assertEquals(2, result.cpuCores.size)
            assertEquals(1_800_000, result.cpuCores[0].freqKHz)
            assertEquals(2_400_000, result.cpuCores[1].freqKHz)
            assertNull(result.gpu)
            assertEquals(88, result.battery.levelPct)
            assertEquals(320, result.battery.tempDeciC)
            assertEquals(350, result.battery.currentMa)
            assertEquals(8000, result.mem.totalMb)
            assertEquals(4000, result.mem.availableMb)
            assertEquals("wifi", result.netType)
        } finally {
            root.deleteRecursively()
        }
    }
}
