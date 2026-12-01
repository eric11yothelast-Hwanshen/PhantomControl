package pc.agent

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import pc.shared.protocol.AgentHello
import pc.shared.protocol.AgentPong
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ServerPing
import pc.shared.protocol.ServerWelcome
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PcWiringTest {

    private val sampleDeviceInfo = DeviceInfo(
        model = "Pixel 9",
        brand = "Google",
        androidVersion = "15",
        sdkInt = 35,
        screenSize = "1080x2400",
        isTablet = false,
        batteryCapacityMah = 4700,
    )

    private fun sampleConfig() = AgentConnectionConfig(
        host = "127.0.0.1",
        port = 48071,
        authToken = "ephemeral-${UUID.randomUUID()}",
    )

    private class FakeWsSession(
        private val closeCodeValue: Short? = 1000,
    ) : PcWsSession {
        val sentFrames = mutableListOf<String>()
        private val incoming = Channel<String>(Channel.UNLIMITED)
        var closed: Boolean = false
            private set

        fun enqueueIncoming(text: String) {
            incoming.trySend(text)
        }

        fun closeIncoming() {
            incoming.close()
        }

        override suspend fun sendText(text: String) {
            sentFrames += text
        }

        override suspend fun receiveTextOrNull(): String? =
            incoming.receiveCatching().getOrNull()

        override suspend fun closeCode(): Short? = closeCodeValue

        override suspend fun close(code: Short, reason: String) {
            closed = true
            incoming.close()
        }
    }

    @Test
    fun exponentialBackoffDoublesUpTo30sAndResets() {
        val backoff = ExponentialBackoff()
        assertEquals(1_000L, backoff.nextDelayMs())
        assertEquals(2_000L, backoff.nextDelayMs())
        assertEquals(4_000L, backoff.nextDelayMs())
        assertEquals(8_000L, backoff.nextDelayMs())
        assertEquals(16_000L, backoff.nextDelayMs())
        assertEquals(30_000L, backoff.nextDelayMs())
        assertEquals(30_000L, backoff.nextDelayMs())

        backoff.reset()
        assertEquals(1_000L, backoff.nextDelayMs())
    }

    @Test
    fun sendsHelloHandlesWelcomePingAndCommand() = runTest {
        val session = FakeWsSession()
        val config = sampleConfig()
        val deviceId = "device-001"

        session.enqueueIncoming(
            EnvelopeCodec.encode(
                ServerWelcome(
                    msgId = "w-1",
                    ts = 100L,
                    ok = true,
                    serverVersion = "0.1.0",
                    heartbeatMs = 5_000,
                    commandRegistryVersion = 1,
                ),
            ),
        )
        session.enqueueIncoming(
            EnvelopeCodec.encode(
                ServerPing(msgId = "p-1", ts = 200L),
            ),
        )
        session.enqueueIncoming(
            EnvelopeCodec.encode(
                CmdRequest(
                    msgId = "c-1",
                    deviceId = deviceId,
                    ts = 300L,
                    cmd = CommandRegistry.SHELL_EXEC,
                    args = buildJsonObject { put("command", "echo hi") },
                ),
            ),
        )
        session.closeIncoming()

        val transport = object : PcWsTransport {
            override suspend fun connect(url: String): PcWsSession {
                assertEquals("ws://127.0.0.1:48071/pc", url)
                return session
            }
        }

        val wiring = PcWiring(
            transport = transport,
            commandHandler = { req ->
                CmdResult(
                    msgId = "res-1",
                    replyTo = req.msgId,
                    deviceId = deviceId,
                    ts = 301L,
                    cmd = req.cmd,
                    ok = true,
                    exitCode = 0,
                    stdout = "hi\n",
                    stderr = "",
                )
            },
        )

        wiring.runSingleSession(config, deviceId, sampleDeviceInfo, Capabilities.V1)

        assertEquals(3, session.sentFrames.size)

        val hello = assertIs<AgentHello>(EnvelopeCodec.decode(session.sentFrames[0]))
        assertEquals(deviceId, hello.deviceId)
        assertEquals(config.authToken, hello.authToken)
        assertEquals(sampleDeviceInfo, hello.deviceInfo)
        assertEquals(listOf("shell"), hello.capabilities)

        val pong = assertIs<AgentPong>(EnvelopeCodec.decode(session.sentFrames[1]))
        assertEquals("p-1", pong.replyTo)
        assertEquals(deviceId, pong.deviceId)

        val cmdResult = assertIs<CmdResult>(EnvelopeCodec.decode(session.sentFrames[2]))
        assertEquals("c-1", cmdResult.replyTo)
        assertTrue(cmdResult.ok)
        assertEquals("hi\n", cmdResult.stdout)
    }

    @Test
    fun welcomeFalseTransitionsToAuthFailed() = runTest {
        val session = FakeWsSession()
        session.enqueueIncoming(
            EnvelopeCodec.encode(
                ServerWelcome(msgId = "w-2", ts = 100L, ok = false),
            ),
        )
        val transport = object : PcWsTransport {
            override suspend fun connect(url: String): PcWsSession = session
        }

        val wiring = PcWiring(transport = transport)
        wiring.runSingleSession(sampleConfig(), "dev-1", sampleDeviceInfo, Capabilities.V1)

        assertIs<ConnectionState.AuthFailed>(wiring.state.value)
        assertTrue(session.closed)
    }

    @Test
    fun closeCode4401TransitionsToAuthFailed() = runTest {
        val session = FakeWsSession(closeCodeValue = PcWiring.CLOSE_CODE_AUTH_DENIED)
        session.closeIncoming()
        val transport = object : PcWsTransport {
            override suspend fun connect(url: String): PcWsSession = session
        }

        val wiring = PcWiring(transport = transport)
        wiring.runSingleSession(sampleConfig(), "dev-1", sampleDeviceInfo, Capabilities.V1)

        assertIs<ConnectionState.AuthFailed>(wiring.state.value)
    }
}
