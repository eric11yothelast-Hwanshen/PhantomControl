package pc.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import pc.shared.protocol.AppOpEntry
import pc.shared.protocol.AppOpsQueryResult
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.PowerFieldAvailability
import pc.shared.protocol.PowerSnapshotResult
import pc.shared.protocol.WakelockEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WakelockHunterServiceTest {

    private fun sampleDeviceInfo() = DeviceInfo("Pixel", "Google", "15", 35, "1080x2400", false, 4700)

    @Test
    fun stripAndRestoreRoundTripsOriginalAppOpsAndComputesDiff() = runTest {
        assertEquals(12, CommandRegistry.VERSION)

        val dm = DeviceManager()
        val router = CommandRouter(dm)
        val appOpState = mutableMapOf(
            "RUN_IN_BACKGROUND" to "allow",
            "WAKE_LOCK" to "default",
        )
        val setHistory = mutableListOf<Triple<String, String, String>>()

        val beforePower = PowerSnapshotResult(
            wakefulness = "Awake",
            wakelocks = listOf(
                WakelockEntry("Sync", "PARTIAL_WAKE_LOCK", 101, 200, "com.noisy.app", heldMs = 90_000L, wakeupCount = 20),
                WakelockEntry("Light", "PARTIAL_WAKE_LOCK", 102, 201, "com.quiet.app", heldMs = 1_000L, wakeupCount = 1),
            ),
            totalWakeups = 21,
            availability = PowerFieldAvailability(true, true, true, true),
        )
        val afterPower = PowerSnapshotResult(
            wakefulness = "Awake",
            wakelocks = listOf(
                WakelockEntry("Sync", "PARTIAL_WAKE_LOCK", 101, 200, "com.noisy.app", heldMs = 5_000L, wakeupCount = 2),
            ),
            totalWakeups = 3,
            availability = PowerFieldAvailability(true, true, true, true),
        )

        dm.register(
            DeviceSession(
                deviceId = "d1",
                deviceInfo = sampleDeviceInfo(),
                capabilities = listOf("shell", "appops"),
                sendText = { raw ->
                    val msg = EnvelopeCodec.decode(raw)
                    if (msg is CmdRequest) {
                        when (msg.cmd) {
                            CommandRegistry.APPOPS_QUERY -> {
                                val pkg = msg.args["packageName"]!!.jsonPrimitive.content
                                router.onResult(
                                    CmdResult(
                                        msgId = "r-q",
                                        replyTo = msg.msgId,
                                        deviceId = "d1",
                                        ts = 1L,
                                        cmd = msg.cmd,
                                        ok = true,
                                        data = EnvelopeCodec.json.encodeToJsonElement(
                                            AppOpsQueryResult(
                                                packageName = pkg,
                                                ops = appOpState.map { AppOpEntry(it.key, it.value) },
                                            ),
                                        ).jsonObject,
                                    ),
                                )
                            }
                            CommandRegistry.APPOPS_SET -> {
                                val pkg = msg.args["packageName"]!!.jsonPrimitive.content
                                val op = msg.args["op"]!!.jsonPrimitive.content
                                val mode = msg.args["mode"]!!.jsonPrimitive.content
                                appOpState[op] = mode
                                setHistory += Triple(pkg, op, mode)
                                router.onResult(
                                    CmdResult("r-s", msg.msgId, "d1", 2L, msg.cmd, ok = true),
                                )
                            }
                            CommandRegistry.PROC_SNAPSHOT -> {
                                router.onResult(
                                    CmdResult(
                                        msgId = "r-p",
                                        replyTo = msg.msgId,
                                        deviceId = "d1",
                                        ts = 3L,
                                        cmd = msg.cmd,
                                        ok = true,
                                        data = EnvelopeCodec.json.encodeToJsonElement(beforePower).jsonObject,
                                    ),
                                )
                            }
                        }
                    }
                },
                lastPongMs = 1L,
            ),
        )

        val service = WakelockHunterService(router)

        // 1. 可疑套件排序置頂
        val ranked = WakelockHunterService.rankSuspiciousPackages(beforePower)
        assertEquals("com.noisy.app", ranked.first().packageName)

        // 2. 一鍵剝權（先查詢並快取原值，再設 ignore）
        val (stripOk, _) = service.stripPackage("d1", "com.noisy.app", beforePower)
        assertTrue(stripOk)
        assertEquals("ignore", appOpState["RUN_IN_BACKGROUND"])
        assertEquals("ignore", appOpState["WAKE_LOCK"])

        // 3. 一鍵還原（精確寫回原值 allow / default）
        val (restoreOk, _) = service.restorePackage("d1", "com.noisy.app")
        assertTrue(restoreOk)
        assertEquals("allow", appOpState["RUN_IN_BACKGROUND"])
        assertEquals("default", appOpState["WAKE_LOCK"])
        assertNull(service.getStripSnapshot("d1", "com.noisy.app"))

        // 4. 剝權前後量化對比
        val diff = WakelockHunterService.computeDiff("com.noisy.app", beforePower, afterPower)
        assertEquals(-85_000L, diff.deltaHeldMs)
        assertEquals(-18, diff.deltaWakeups)
        assertEquals(0, diff.deltaWakelockCount)
    }
}
