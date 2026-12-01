package pc.core

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CommandRouterTest {

    private val sampleInfo = DeviceInfo(
        model = "Pixel 9",
        brand = "Google",
        androidVersion = "15",
        sdkInt = 35,
        screenSize = "1080x2400",
        isTablet = false,
        batteryCapacityMah = 4700,
    )

    @Test
    fun dispatchPairsRequestAndResultByCorrelationId() = runTest {
        val dm = DeviceManager()
        val sent = mutableListOf<String>()
        val router = CommandRouter(dm)

        dm.register(
            DeviceSession(
                deviceId = "dev-1",
                deviceInfo = sampleInfo,
                capabilities = listOf("shell"),
                sendText = { raw ->
                    sent += raw
                    val req = assertIs<CmdRequest>(EnvelopeCodec.decode(raw))
                    router.onResult(
                        CmdResult(
                            msgId = "res-1",
                            replyTo = req.msgId,
                            deviceId = "dev-1",
                            ts = 100L,
                            cmd = req.cmd,
                            ok = true,
                            exitCode = 0,
                            stdout = "battery: 90\n",
                            stderr = "",
                            data = buildJsonObject {
                                put("exitCode", 0)
                                put("stdout", "battery: 90\n")
                                put("stderr", "")
                            },
                        ),
                    )
                },
                lastPongMs = 1000L,
                status = DeviceStatus.ONLINE,
            ),
        )

        val result = router.execShell("dev-1", "dumpsys battery", timeoutMs = 5_000)
        assertTrue(result.ok)
        assertEquals(0, result.exitCode)
        assertEquals("battery: 90\n", result.stdout)
        assertEquals(0, router.pendingCount)
        assertEquals(1, sent.size)
    }

    @Test
    fun dispatchTimesOutAndLateOrphanResultIsDiscardedAndLogged() = runTest {
        val dm = DeviceManager()
        val logs = mutableListOf<String>()
        val router = CommandRouter(dm, logger = { logs += it })
        var capturedMsgId = ""

        dm.register(
            DeviceSession(
                deviceId = "dev-slow",
                deviceInfo = sampleInfo,
                capabilities = listOf("shell"),
                sendText = { raw ->
                    val req = assertIs<CmdRequest>(EnvelopeCodec.decode(raw))
                    capturedMsgId = req.msgId
                },
                lastPongMs = 1000L,
                status = DeviceStatus.ONLINE,
            ),
        )

        val result = router.execShell("dev-slow", "sleep 30", timeoutMs = 50)
        assertFalse(result.ok)
        assertEquals(ErrorCodes.COMMAND_TIMEOUT, result.error?.code)
        assertEquals(0, router.pendingCount)

        // 模擬逾時後才抵達的遲到回應
        val accepted = router.onResult(
            CmdResult(
                msgId = "late-res",
                replyTo = capturedMsgId,
                deviceId = "dev-slow",
                ts = 2000L,
                cmd = CommandRegistry.SHELL_EXEC,
                ok = true,
                exitCode = 0,
                stdout = "too late",
                stderr = "",
            ),
        )
        assertFalse(accepted)
        assertEquals(1L, router.orphanCount)
        assertTrue(logs.any { it.contains(capturedMsgId) })
    }

    @Test
    fun dispatchRejectsOfflineDeviceAndUnregisteredCommand() = runTest {
        val dm = DeviceManager()
        val router = CommandRouter(dm)

        dm.register(
            DeviceSession(
                deviceId = "dev-offline",
                deviceInfo = sampleInfo,
                capabilities = listOf("shell"),
                sendText = {},
                lastPongMs = 1000L,
                status = DeviceStatus.OFFLINE,
            ),
        )

        val offlineRes = router.execShell("dev-offline", "echo hi")
        assertFalse(offlineRes.ok)
        assertEquals(ErrorCodes.CAPABILITY_MISSING, offlineRes.error?.code)

        val unknownCmdRes = router.dispatch("dev-offline", "unknown.cmd")
        assertFalse(unknownCmdRes.ok)
        assertEquals(ErrorCodes.CAPABILITY_MISSING, unknownCmdRes.error?.code)
    }

    @Test
    fun concurrentDispatchesMatchTheirOwnReplies() = runTest {
        val dm = DeviceManager()
        val router = CommandRouter(dm)

        dm.register(
            DeviceSession(
                deviceId = "dev-concurrent",
                deviceInfo = sampleInfo,
                capabilities = listOf("shell"),
                sendText = { _ -> },
                lastPongMs = 1000L,
                status = DeviceStatus.ONLINE,
            ),
        )

        // 改用記錄 reqId 的 session 來亂序回覆
        val requests = mutableListOf<CmdRequest>()
        dm.register(
            DeviceSession(
                deviceId = "dev-concurrent",
                deviceInfo = sampleInfo,
                capabilities = listOf("shell"),
                sendText = { raw ->
                    requests += assertIs<CmdRequest>(EnvelopeCodec.decode(raw))
                },
                lastPongMs = 1000L,
                status = DeviceStatus.ONLINE,
            ),
        )

        coroutineScope {
            val d1 = async { router.execShell("dev-concurrent", "echo one", 5_000) }
            val d2 = async { router.execShell("dev-concurrent", "echo two", 5_000) }
            while (requests.size < 2) {
                delay(5)
            }
            // 刻意反向順序回傳
            val second = requests[1]
            val first = requests[0]
            router.onResult(
                CmdResult(
                    msgId = "r2",
                    replyTo = second.msgId,
                    deviceId = "dev-concurrent",
                    ts = 2L,
                    cmd = CommandRegistry.SHELL_EXEC,
                    ok = true,
                    exitCode = 0,
                    stdout = "two\n",
                    stderr = "",
                ),
            )
            router.onResult(
                CmdResult(
                    msgId = "r1",
                    replyTo = first.msgId,
                    deviceId = "dev-concurrent",
                    ts = 1L,
                    cmd = CommandRegistry.SHELL_EXEC,
                    ok = true,
                    exitCode = 0,
                    stdout = "one\n",
                    stderr = "",
                ),
            )

            assertEquals("one\n", d1.await().stdout)
            assertEquals("two\n", d2.await().stdout)
        }
    }
}
