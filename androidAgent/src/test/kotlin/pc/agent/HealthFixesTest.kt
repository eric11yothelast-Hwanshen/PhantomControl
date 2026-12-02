package pc.agent

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import pc.service.ShellResult
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ServerWelcome
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class HealthFixesTest {

    private class FakeJavaProcess(content: String) : Process() {
        private val input = ByteArrayInputStream(content.toByteArray())
        private val error = ByteArrayInputStream(ByteArray(0))
        private val output = ByteArrayOutputStream()
        var destroyed = false

        override fun getOutputStream(): OutputStream = output
        override fun getInputStream(): InputStream = input
        override fun getErrorStream(): InputStream = error
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = 0
        override fun destroy() {
            destroyed = true
        }

        override fun destroyForcibly(): Process {
            destroyed = true
            return this
        }
    }

    @Test
    fun logcatUsesShizukuNewProcessPathAndDestroysCleanly() {
        var capturedCmd: Array<String>? = null
        val fakeProc = FakeJavaProcess("12-01 10:00:00.000 I/TestTag( 100): hello\n")

        val managed = LogcatSessionManager.createShizukuLogcatProcess { cmd, _, _ ->
            capturedCmd = cmd
            fakeProc
        }

        assertContentEquals(arrayOf("logcat", "-v", "time"), capturedCmd)
        val line = managed.inputStream.bufferedReader().readLine()
        assertEquals("12-01 10:00:00.000 I/TestTag( 100): hello", line)

        managed.destroy()
        assertTrue(fakeProc.destroyed)
    }

    @Test
    fun wmDisplayRestoreWritesBackPreviousOverrideSnapshotWithoutReset() = runTest {
        val executed = mutableListOf<String>()
        val executor = AgentCommandExecutor(
            execShell = { cmd, _ ->
                executed += cmd
                when (cmd) {
                    "wm size" -> ShellResult(
                        0,
                        "Physical size: 1080x2400\nOverride size: 900x2000\n",
                        "",
                        false,
                    )

                    "wm density" -> ShellResult(
                        0,
                        "Physical density: 420\nOverride density: 380\n",
                        "",
                        false,
                    )

                    "settings get system peak_refresh_rate" -> ShellResult(0, "90.0\n", "", false)
                    else -> ShellResult(0, "", "", false)
                }
            },
        )

        val setRes = executor.execute(
            CmdRequest(
                msgId = "m1",
                deviceId = "dev-wm",
                ts = 1L,
                cmd = CommandRegistry.DISPLAY_SET,
                args = buildJsonObject {
                    put("size", "720x1600")
                    put("density", 320)
                },
            ),
            "dev-wm",
        )
        assertTrue(setRes.ok)
        assertTrue("wm size 720x1600" in executed)
        assertTrue("wm density 320" in executed)

        val restoreRes = executor.execute(
            CmdRequest(
                msgId = "m2",
                deviceId = "dev-wm",
                ts = 2L,
                cmd = CommandRegistry.DISPLAY_SET,
                args = buildJsonObject { put("restore", true) },
            ),
            "dev-wm",
        )
        assertTrue(restoreRes.ok)
        assertTrue("wm size 900x2000" in executed)
        assertTrue("wm density 380" in executed)
        assertTrue("settings put system peak_refresh_rate 90.0" in executed)
        assertFalse(executed.any { it.contains("reset") })
    }

    @Test
    fun pcWiringStartIsIdempotentForSameConfigAndDevice() = runTest {
        var connectCount = 0
        val transport = object : PcWsTransport {
            override suspend fun connect(url: String): PcWsSession {
                connectCount += 1
                val ch = Channel<String>(Channel.UNLIMITED)
                ch.trySend(
                    EnvelopeCodec.encode(
                        ServerWelcome(
                            msgId = "w-$connectCount",
                            ts = 10L,
                            ok = true,
                            serverVersion = "0.2.0",
                            heartbeatMs = 5_000,
                            commandRegistryVersion = 1,
                        ),
                    ),
                )
                return object : PcWsSession {
                    override suspend fun sendText(text: String) = Unit
                    override suspend fun receiveTextOrNull(): String? = ch.receiveCatching().getOrNull()
                    override suspend fun closeCode(): Short? = null
                    override suspend fun close(code: Short, reason: String) {
                        ch.close()
                    }
                }
            }
        }

        val wiring = PcWiring(transport = transport)
        val cfg = AgentConnectionConfig("192.168.1.10", 48071, "ephemeral-${UUID.randomUUID()}")
        val info = DeviceInfo("Pixel", "Google", "15", 35, "1080x2400", false, 4500)

        wiring.start(this, cfg, "dev-1", info)
        runCurrent()
        wiring.start(this, cfg, "dev-1", info)
        runCurrent()

        assertEquals(1, connectCount)
        wiring.close()
    }
}
