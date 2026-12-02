package pc.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import pc.shared.protocol.AgentHello
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ServerWelcome
import java.io.IOException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionWatchdogTest {

    private val sampleInfo = DeviceInfo(
        model = "Pixel 9",
        brand = "Google",
        androidVersion = "15",
        sdkInt = 35,
        screenSize = "1080x2400",
        isTablet = false,
        batteryCapacityMah = 4700,
    )

    private class ControllableSession : PcWsSession {
        val sent = mutableListOf<String>()
        private val incoming = Channel<String>(Channel.UNLIMITED)
        val cmdResultSent = CompletableDeferred<CmdResult>()

        fun pushIncoming(text: String) {
            incoming.trySend(text)
        }

        fun dropConnection() {
            incoming.close()
        }

        override suspend fun sendText(text: String) {
            sent += text
            val decoded = runCatching { EnvelopeCodec.decode(text) }.getOrNull()
            if (decoded is CmdResult) {
                cmdResultSent.complete(decoded)
            }
        }

        override suspend fun receiveTextOrNull(): String? =
            incoming.receiveCatching().getOrNull()

        override suspend fun closeCode(): Short? = 1006

        override suspend fun close(code: Short, reason: String) {
            incoming.close()
        }
    }

    @Test
    fun reconnectsAfter10SecondNetworkOutageReHelloAndRestoresCommands() = runTest {
        val observedDelays = mutableListOf<Long>()
        val watchdog = ConnectionWatchdog(
            delayFn = { ms ->
                observedDelays += ms
                delay(ms)
            },
        )

        var networkUp = true
        val sessions = mutableListOf<ControllableSession>()
        val transport = object : PcWsTransport {
            override suspend fun connect(url: String): PcWsSession {
                if (!networkUp) {
                    throw IOException("網路中斷（模擬關閉 Wi-Fi）")
                }
                val s = ControllableSession()
                s.pushIncoming(
                    EnvelopeCodec.encode(
                        ServerWelcome(
                            msgId = "w-${sessions.size + 1}",
                            ts = 100L,
                            ok = true,
                            serverVersion = "0.1.0",
                            heartbeatMs = 5_000,
                            commandRegistryVersion = 1,
                        ),
                    ),
                )
                sessions += s
                return s
            }
        }

        val wiring = PcWiring(
            transport = transport,
            watchdog = watchdog,
            commandHandler = { req ->
                CmdResult(
                    msgId = "res-${req.msgId}",
                    replyTo = req.msgId,
                    deviceId = "dev-wifi",
                    ts = 200L,
                    cmd = req.cmd,
                    ok = true,
                    exitCode = 0,
                    stdout = "recovered-ok\n",
                    stderr = "",
                )
            },
        )

        val config = AgentConnectionConfig(
            host = "127.0.0.1",
            port = 48071,
            authToken = "ephemeral-${UUID.randomUUID()}",
        )

        wiring.start(this, config, "dev-wifi", sampleInfo, Capabilities.V1)
        runCurrent()

        // 首次連線成功
        assertEquals(1, sessions.size)
        assertIs<ConnectionState.Connected>(wiring.state.value)
        assertIs<AgentHello>(EnvelopeCodec.decode(sessions[0].sent.first()))

        // 模擬關閉 Wi-Fi 並斷線 10 秒
        networkUp = false
        sessions[0].dropConnection()
        runCurrent()
        assertIs<ConnectionState.Reconnecting>(wiring.state.value)

        // 推進 10 秒虛擬時間（應觸發 1s、2s、4s、8s 退避排程）
        advanceTimeBy(10_000L)
        runCurrent()
        assertTrue(observedDelays.size >= 3)
        assertEquals(listOf(1_000L, 2_000L, 4_000L), observedDelays.take(3))

        // 恢復網路並推進剩餘退避時間，驗證自動重連＋重新 hello
        networkUp = true
        advanceTimeBy(10_000L)
        runCurrent()

        assertEquals(2, sessions.size)
        assertIs<ConnectionState.Connected>(wiring.state.value)
        assertEquals(0, watchdog.currentAttempt())
        assertIs<AgentHello>(EnvelopeCodec.decode(sessions[1].sent.first()))

        // 驗證重連後命令執行能力恢復
        sessions[1].pushIncoming(
            EnvelopeCodec.encode(
                CmdRequest(
                    msgId = "cmd-after-reconnect",
                    deviceId = "dev-wifi",
                    ts = 300L,
                    cmd = CommandRegistry.SHELL_EXEC,
                    args = buildJsonObject { put("command", "echo ok") },
                ),
            ),
        )
        runCurrent()

        val result = sessions[1].cmdResultSent.await()
        assertEquals("cmd-after-reconnect", result.replyTo)
        assertTrue(result.ok)
        assertEquals("recovered-ok\n", result.stdout)

        wiring.stop()
    }

    @Test
    fun notifyNetworkRestoredWakesBackoffImmediately() = runTest {
        val watchdog = ConnectionWatchdog(initialDelayMs = 30_000L, maxDelayMs = 30_000L)
        var networkUp = false
        val sessions = mutableListOf<ControllableSession>()

        val transport = object : PcWsTransport {
            override suspend fun connect(url: String): PcWsSession {
                if (!networkUp) {
                    throw IOException("Network is unreachable")
                }
                val s = ControllableSession()
                s.pushIncoming(
                    EnvelopeCodec.encode(
                        ServerWelcome(
                            msgId = "w-wake",
                            ts = 100L,
                            ok = true,
                            serverVersion = "0.2.0",
                            heartbeatMs = 5_000,
                            commandRegistryVersion = 1,
                        ),
                    ),
                )
                sessions += s
                return s
            }
        }

        val wiring = PcWiring(transport = transport, watchdog = watchdog)
        val config = AgentConnectionConfig(
            host = "192.168.1.5",
            port = 48071,
            authToken = "ephemeral-${UUID.randomUUID()}",
        )

        wiring.start(this, config, "dev-wake", sampleInfo, Capabilities.V2)
        runCurrent()

        // 首次失敗進入 30 秒退避
        assertIs<ConnectionState.Reconnecting>(wiring.state.value)
        assertEquals(0, sessions.size)

        // 僅推進 500ms 後呼叫 notifyNetworkRestored，應立即喚醒重連而不需等 30 秒
        advanceTimeBy(500L)
        networkUp = true
        wiring.notifyNetworkRestored()
        runCurrent()

        assertEquals(1, sessions.size)
        assertIs<ConnectionState.Connected>(wiring.state.value)
        assertEquals(0, watchdog.currentAttempt())

        wiring.stop()
    }
}
