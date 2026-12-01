package pc.core

import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import pc.shared.protocol.AgentHello
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.PcError
import pc.shared.protocol.ServerPing
import pc.shared.protocol.ServerWelcome
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PcServerTest {

    private val sampleInfo = DeviceInfo(
        model = "Pixel 9",
        brand = "Google",
        androidVersion = "15",
        sdkInt = 35,
        screenSize = "1080x2400",
        isTablet = false,
        batteryCapacityMah = 4700,
    )

    private fun createTempTokenStore(): Pair<TokenStore, () -> Unit> {
        val dir = Files.createTempDirectory("pc-server-test")
        val store = TokenStore(dir.resolve("token"))
        return store to { dir.toFile().deleteRecursively() }
    }

    @Test
    fun wrongTokenReturnsAuthDeniedAndCloses4401() = testApplication {
        val (tokenStore, cleanup) = createTempTokenStore()
        try {
            val deviceManager = DeviceManager()
            val server = PcServer(tokenStore = tokenStore, deviceManager = deviceManager)
            application { server.configureApplication(this) }

            val client = createClient { install(WebSockets) }
            client.webSocket("/pc") {
                val hello = AgentHello(
                    msgId = "h-1",
                    deviceId = "dev-bad",
                    ts = 1000L,
                    authToken = "wrong-token-value",
                    deviceInfo = sampleInfo,
                    capabilities = listOf("shell"),
                )
                send(Frame.Text(EnvelopeCodec.encode(hello)))

                val errFrame = incoming.receive() as Frame.Text
                val errMsg = assertIs<PcError>(EnvelopeCodec.decode(errFrame.readText()))
                assertEquals(ErrorCodes.AUTH_DENIED, errMsg.code)

                val reason = closeReason.await()
                assertEquals(PcServer.CLOSE_CODE_AUTH_DENIED, reason?.code)
            }
            assertTrue(deviceManager.listDevices().isEmpty())
        } finally {
            cleanup()
        }
    }

    @Test
    fun twoConcurrentSessionsDoNotInterfere() = testApplication {
        val (tokenStore, cleanup) = createTempTokenStore()
        try {
            val validToken = tokenStore.getOrCreateToken()
            val deviceManager = DeviceManager()
            val server = PcServer(
                tokenStore = tokenStore,
                deviceManager = deviceManager,
                heartbeatIntervalMs = 60_000L,
            )
            application { server.configureApplication(this) }

            val client = createClient { install(WebSockets) }

            coroutineScope {
                val ready1 = CompletableDeferred<Unit>()
                val ready2 = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()

                val session1 = async {
                    client.webSocket("/pc") {
                        send(
                            Frame.Text(
                                EnvelopeCodec.encode(
                                    AgentHello(
                                        msgId = "h-dev-1",
                                        deviceId = "dev-1",
                                        ts = 1000L,
                                        authToken = validToken,
                                        deviceInfo = sampleInfo.copy(model = "Pixel 9"),
                                        capabilities = listOf("shell"),
                                    ),
                                ),
                            ),
                        )
                        val welcome = assertIs<ServerWelcome>(
                            EnvelopeCodec.decode((incoming.receive() as Frame.Text).readText()),
                        )
                        assertTrue(welcome.ok)
                        assertEquals(CommandRegistry.VERSION, welcome.commandRegistryVersion)
                        ready1.complete(Unit)
                        release.await()
                    }
                }

                val session2 = async {
                    client.webSocket("/pc") {
                        send(
                            Frame.Text(
                                EnvelopeCodec.encode(
                                    AgentHello(
                                        msgId = "h-dev-2",
                                        deviceId = "dev-2",
                                        ts = 1001L,
                                        authToken = validToken,
                                        deviceInfo = sampleInfo.copy(model = "Galaxy Tab S9", isTablet = true),
                                        capabilities = listOf("shell"),
                                    ),
                                ),
                            ),
                        )
                        val welcome = assertIs<ServerWelcome>(
                            EnvelopeCodec.decode((incoming.receive() as Frame.Text).readText()),
                        )
                        assertTrue(welcome.ok)
                        ready2.complete(Unit)
                        release.await()
                    }
                }

                ready1.await()
                ready2.await()
                val devices = deviceManager.listDevices()
                assertEquals(2, devices.size)
                assertEquals(listOf("dev-1", "dev-2"), devices.map { it.deviceId })
                assertTrue(devices.all { it.status == DeviceStatus.ONLINE })

                release.complete(Unit)
                session1.await()
                session2.await()
            }
        } finally {
            cleanup()
        }
    }

    @Test
    fun heartbeatTimeoutMarksDeviceOfflineWithoutClosing() = testApplication {
        val (tokenStore, cleanup) = createTempTokenStore()
        try {
            val validToken = tokenStore.getOrCreateToken()
            val deviceManager = DeviceManager()
            val server = PcServer(
                tokenStore = tokenStore,
                deviceManager = deviceManager,
                heartbeatIntervalMs = 50L,
                heartbeatTimeoutMs = 120L,
            )
            application { server.configureApplication(this) }

            val client = createClient { install(WebSockets) }
            client.webSocket("/pc") {
                send(
                    Frame.Text(
                        EnvelopeCodec.encode(
                            AgentHello(
                                msgId = "h-hb",
                                deviceId = "dev-hb",
                                ts = 1000L,
                                authToken = validToken,
                                deviceInfo = sampleInfo,
                                capabilities = listOf("shell"),
                            ),
                        ),
                    ),
                )
                val welcome = assertIs<ServerWelcome>(
                    EnvelopeCodec.decode((incoming.receive() as Frame.Text).readText()),
                )
                assertTrue(welcome.ok)

                // 收到 ping 但故意不回 pong，等待超過 heartbeatTimeoutMs
                val ping = assertIs<ServerPing>(
                    EnvelopeCodec.decode((incoming.receive() as Frame.Text).readText()),
                )
                assertEquals("dev-hb", ping.deviceId)

                delay(200)
                val session = assertNotNull(deviceManager.getSession("dev-hb"))
                assertEquals(DeviceStatus.OFFLINE, session.status)
            }
        } finally {
            cleanup()
        }
    }

    @Test
    fun unauthenticatedCmdRequestIsRejectedWith4401() = testApplication {
        val (tokenStore, cleanup) = createTempTokenStore()
        try {
            val deviceManager = DeviceManager()
            val server = PcServer(tokenStore = tokenStore, deviceManager = deviceManager)
            application { server.configureApplication(this) }

            val client = createClient { install(WebSockets) }
            client.webSocket("/pc") {
                val req = CmdRequest(
                    msgId = "cmd-unauth",
                    deviceId = "dev-x",
                    ts = 1000L,
                    cmd = CommandRegistry.SHELL_EXEC,
                    args = buildJsonObject { put("command", "id") },
                )
                send(Frame.Text(EnvelopeCodec.encode(req)))

                val errFrame = incoming.receive() as Frame.Text
                val errMsg = assertIs<PcError>(EnvelopeCodec.decode(errFrame.readText()))
                assertEquals(ErrorCodes.AUTH_DENIED, errMsg.code)

                val reason = closeReason.await()
                assertEquals(PcServer.CLOSE_CODE_AUTH_DENIED, reason?.code)
            }
            assertTrue(deviceManager.listDevices().isEmpty())
        } finally {
            cleanup()
        }
    }
}
