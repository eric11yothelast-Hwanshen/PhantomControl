package pc.agent

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import pc.service.ShellResult
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.PowerSnapshotResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WakelockParserTest {

    @Test
    fun parsesModernAndLegacyDumpsysPowerWithHonestAvailability() {
        val modernFixture = """
            POWER MANAGER (dumpsys power)
            mWakefulness=Awake
            Wake Locks: size=2
              PARTIAL_WAKE_LOCK              'SyncWorker' ACQ=-2m30s500ms (uid=10200 pid=3210 pkg=com.noisy.app)
              PARTIAL_WAKE_LOCK              'AudioMix' ACQ=-15s (uid=1041 pid=900)

            Suspend Blockers: size=1
        """.trimIndent()

        val batteryStatsFixture = """
            Total wakeup alarms: 42
            Wake lock SyncWorker: 5m 10s partial (18 times)
        """.trimIndent()

        val modern = WakelockParser.parse(modernFixture, batteryStatsFixture)
        assertEquals("Awake", modern.wakefulness)
        assertTrue(modern.availability.wakefulness)
        assertTrue(modern.availability.wakeLocks)
        assertTrue(modern.availability.heldDuration)
        assertTrue(modern.availability.batteryStatsWakeups)
        assertEquals(42, modern.totalWakeups)
        assertEquals(2, modern.wakelocks.size)

        val first = modern.wakelocks[0]
        assertEquals("SyncWorker", first.tag)
        assertEquals("com.noisy.app", first.packageName)
        assertEquals(150_500L, first.heldMs)
        assertEquals(18, first.wakeupCount)

        // 舊版格式：缺少 ACQ= 與 pkg= 與 mWakefulness，缺欄位必須為 null 且 availability 為 false
        val legacyFixture = """
            Wake Locks: size=1
              PARTIAL_WAKE_LOCK              'LegacyLock' (uid=10100, pid=1111)
        """.trimIndent()

        val legacy = WakelockParser.parse(legacyFixture, batteryStatsOutput = null)
        assertNull(legacy.wakefulness)
        assertFalse(legacy.availability.wakefulness)
        assertTrue(legacy.availability.wakeLocks)
        assertFalse(legacy.availability.heldDuration)
        assertFalse(legacy.availability.batteryStatsWakeups)
        assertEquals(1, legacy.wakelocks.size)
        assertNull(legacy.wakelocks[0].heldMs)
        assertNull(legacy.wakelocks[0].packageName)
        assertNull(legacy.wakelocks[0].wakeupCount)
    }

    @Test
    fun agentProcSnapshotPowerScopeRunsViaAidlExec() = runTest {
        val commands = mutableListOf<String>()
        val executor = AgentCommandExecutor(
            execShell = { cmd, _ ->
                commands += cmd
                ShellResult(
                    exitCode = 0,
                    stdout = "mWakefulness=Dozing\nWake Locks: size=1\n  PARTIAL_WAKE_LOCK 'BgJob' held=12000ms (uid=10300 pid=4000 pkg=com.bg.app)\n",
                    stderr = "",
                    timedOut = false,
                )
            },
        )

        val res = executor.execute(
            CmdRequest("p1", "d1", 1L, CommandRegistry.PROC_SNAPSHOT, buildJsonObject { put("scope", "power") }),
            "d1",
        )
        assertTrue(res.ok)
        val parsed = EnvelopeCodec.json.decodeFromJsonElement<PowerSnapshotResult>(res.data!!)
        assertEquals("Dozing", parsed.wakefulness)
        assertEquals(12_000L, parsed.wakelocks.single().heldMs)
        assertEquals(listOf("dumpsys power"), commands)
    }
}
