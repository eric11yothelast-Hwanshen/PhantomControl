package pc.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import pc.shared.protocol.AgentHello
import pc.shared.protocol.AgentPong
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ServerPing
import pc.shared.protocol.ServerWelcome
import pc.shared.protocol.ShellExecArgs
import java.net.ServerSocket
import java.nio.file.Files
import java.util.UUID
import kotlin.system.measureNanoTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Phase 1 端到端整合測試（Loopback）：
 * 1. 兩台假 Android Agent 同時透過真實 WebSocket 上線並通過 Token 驗證。
 * 2. 透過 [HttpPcClientGateway] 查詢裝置表驗證兩台皆在線。
 * 3. 對兩台裝置連發 100 次 `shell.exec`，驗證無配對錯亂、無洩漏 pending coroutine、往返延遲 < 30ms。
 * 4. 驗證 Agent 斷線重連後重新 hello 並恢復命令執行能力。
 */
class EndToEndIntegrationTest {

    private fun allocateFreePort(): Int =
        ServerSocket(0).use { it.localPort }

    private fun launchFakeAgent(
        scope: CoroutineScope,
        client: HttpClient,
        port: Int,
        deviceId: String,
        model: String,
        token: String,
        ready: CompletableDeferred<Unit>,
    ): Job = scope.launch(Dispatchers.IO) {
        client.webSocket("ws://127.0.0.1:$port/pc") {
            val hello = AgentHello(
                msgId = UUID.randomUUID().toString(),
                deviceId = deviceId,
                ts = System.currentTimeMillis(),
                authToken = token,
                deviceInfo = DeviceInfo(
                    model = model,
                    brand = "PhantomTest",
                    androidVersion = "15",
                    sdkInt = 35,
                    screenSize = "1080x2400",
                    isTablet = model.contains("Tab"),
                    batteryCapacityMah = 5000,
                ),
                capabilities = listOf("shell"),
            )
            send(Frame.Text(EnvelopeCodec.encode(hello)))

            val firstFrame = incoming.receive() as Frame.Text
            val welcome = assertIs<ServerWelcome>(EnvelopeCodec.decode(firstFrame.readText()))
            assertTrue(welcome.ok)
            ready.complete(Unit)

            for (frame in incoming) {
                if (frame !is Frame.Text) continue
                when (val msg = EnvelopeCodec.decode(frame.readText())) {
                    is ServerPing -> {
                        val pong = AgentPong(
                            msgId = UUID.randomUUID().toString(),
                            replyTo = msg.msgId,
                            deviceId = deviceId,
                            ts = System.currentTimeMillis(),
                        )
                        send(Frame.Text(EnvelopeCodec.encode(pong)))
                    }

                    is CmdRequest -> {
                        val args = EnvelopeCodec.json.decodeFromJsonElement<ShellExecArgs>(msg.args)
                        val out = "[$deviceId] ${args.command}\n"
                        val result = CmdResult(
                            msgId = UUID.randomUUID().toString(),
                            replyTo = msg.msgId,
                            deviceId = deviceId,
                            ts = System.currentTimeMillis(),
                            cmd = msg.cmd,
                            ok = true,
                            exitCode = 0,
                            stdout = out,
                            stderr = "",
                            data = buildJsonObject {
                                put("exitCode", 0)
                                put("stdout", out)
                                put("stderr", "")
                            },
                        )
                        send(Frame.Text(EnvelopeCodec.encode(result)))
                    }

                    else -> Unit
                }
            }
        }
    }

    @Test
    fun twoConcurrentAgentsAnd100ShellExecUnder30msZeroMixup() = runBlocking {
        val tempDir = Files.createTempDirectory("pc-e2e-test")
        val port = allocateFreePort()
        val tokenStore = TokenStore(tempDir.resolve("token"))
        val configStore = ServerConfigStore(tempDir.resolve("config.json"))
        val config = ServerConfig(port = port, listenHost = "127.0.0.1")
        configStore.save(config)
        val token = tokenStore.getOrCreateToken()

        val deviceManager = DeviceManager()
        val router = CommandRouter(deviceManager)
        val server = PcServer(
            tokenStore = tokenStore,
            deviceManager = deviceManager,
            commandRouter = router,
            config = config,
            heartbeatIntervalMs = 60_000L,
        )
        val wsClient = HttpClient(CIO) { install(WebSockets) }

        try {
            server.start(wait = false)

            val readyPhone = CompletableDeferred<Unit>()
            val readyTab = CompletableDeferred<Unit>()
            val phoneJob = launchFakeAgent(this, wsClient, port, "agent-phone", "Pixel 9", token, readyPhone)
            val tabJob = launchFakeAgent(this, wsClient, port, "agent-tablet", "Galaxy Tab S9", token, readyTab)

            readyPhone.await()
            readyTab.await()

            // 1. 透過 HTTP Gateway（CLI 同路徑）驗證兩台裝置同時上線
            val gateway = HttpPcClientGateway(configStore = configStore, tokenStore = tokenStore, connectHost = "127.0.0.1")
            val devices = gateway.listDevices()
            assertEquals(2, devices.size)
            assertEquals(listOf("agent-phone", "agent-tablet"), devices.map { it.deviceId })
            assertTrue(devices.all { it.status == DeviceStatus.ONLINE })

            // 2. 預熱 JIT 與連線管線
            repeat(5) { idx ->
                val warm = router.execShell("agent-phone", "warmup-$idx", 5_000)
                assertTrue(warm.ok)
            }

            // 3. 100 連發 shell.exec（兩台裝置交替＋並行），驗證零配對錯亂與延遲 < 30ms
            val latenciesMs = mutableListOf<Double>()
            for (i in 0 until 100) {
                val target = if (i % 2 == 0) "agent-phone" else "agent-tablet"
                val cmd = "echo seq-$i"
                var result: CmdResult? = null
                val elapsedNanos = measureNanoTime {
                    result = router.execShell(target, cmd, 5_000)
                }
                val r = requireNotNull(result)
                assertTrue(r.ok, "第 $i 次指令失敗：${r.error}")
                assertEquals(0, r.exitCode)
                assertEquals("[$target] $cmd\n", r.stdout)
                latenciesMs += elapsedNanos / 1_000_000.0
            }

            val avgMs = latenciesMs.average()
            val sorted = latenciesMs.sorted()
            val p95Ms = sorted[(sorted.size * 0.95).toInt().coerceAtMost(sorted.lastIndex)]
            assertTrue(
                avgMs < 30.0 && p95Ms < 30.0,
                "往返延遲超過 30ms 上限：avg=${"%.2f".format(avgMs)}ms, p95=${"%.2f".format(p95Ms)}ms",
            )

            // 4. 並行批次壓測：同時對兩台裝置發送 20 筆指令
            val parallelResults = (0 until 20).map { idx ->
                val target = if (idx % 2 == 0) "agent-phone" else "agent-tablet"
                val cmd = "parallel-$idx"
                async {
                    val res = router.execShell(target, cmd, 5_000)
                    Triple(target, cmd, res)
                }
            }.awaitAll()

            for ((target, cmd, res) in parallelResults) {
                assertTrue(res.ok)
                assertEquals("[$target] $cmd\n", res.stdout)
            }

            assertEquals(0, router.pendingCount)
            assertEquals(0L, router.orphanCount)

            // 5. 模擬 phone 斷線後重新連線並恢復命令能力
            phoneJob.cancelAndJoin()
            val reconnectReady = CompletableDeferred<Unit>()
            val phoneJob2 = launchFakeAgent(this, wsClient, port, "agent-phone", "Pixel 9", token, reconnectReady)
            reconnectReady.await()

            val afterReconnect = gateway.execShell("agent-phone", "dumpsys battery", 5_000)
            assertTrue(afterReconnect.ok)
            assertEquals("[agent-phone] dumpsys battery\n", afterReconnect.stdout)

            phoneJob2.cancelAndJoin()
            tabJob.cancelAndJoin()
        } finally {
            wsClient.close()
            server.stop()
            tempDir.toFile().deleteRecursively()
        }
    }
}
