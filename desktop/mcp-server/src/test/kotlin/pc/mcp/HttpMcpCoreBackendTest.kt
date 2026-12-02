package pc.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import pc.core.DeviceManager
import pc.core.DeviceSession
import pc.core.DeviceStatus
import pc.core.HttpPcClientGateway
import pc.core.PcServer
import pc.core.ServerConfig
import pc.core.ServerConfigStore
import pc.core.TelemetryStore
import pc.core.TokenStore
import pc.shared.protocol.BatteryTelemetry
import pc.shared.protocol.CpuCoreTelemetry
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.MemoryTelemetry
import pc.shared.protocol.NetworkTelemetry
import pc.shared.protocol.TelemetryFrame
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HttpMcpCoreBackendTest {

    private fun allocateFreePort(): Int = ServerSocket(0).use { it.localPort }

    @Test
    fun mcpHttpGatewayCoexistsWithPcServerAndEnforcesDangerousFilterAcrossEntrypoints() = runBlocking {
        val port = allocateFreePort()
        val tempDir = Files.createTempDirectory("pc-mcp-gateway")
        val tokenStore = TokenStore(tempDir.resolve("token"))
        val token = tokenStore.getOrCreateToken()
        val configStore = ServerConfigStore(tempDir.resolve("config.json"))
        val config = ServerConfig(listenHost = "127.0.0.1", apiListenHost = "127.0.0.1", port = port)
        configStore.save(config)

        val deviceManager = DeviceManager()
        deviceManager.register(
            DeviceSession(
                deviceId = "dev-gw",
                deviceInfo = DeviceInfo("Pixel 9", "Google", "15", 35, "1080x2400", false, 4700),
                capabilities = listOf("shell.exec"),
                sendText = {},
                lastPongMs = 1234L,
                status = DeviceStatus.ONLINE,
            ),
        )
        val telemetryStore = TelemetryStore()
        telemetryStore.record(
            TelemetryFrame(
                msgId = "t-1",
                deviceId = "dev-gw",
                ts = 5_000L,
                cpu = listOf(CpuCoreTelemetry(0, 2_000_000, loadPct = 25.0)),
                gpu = null,
                battery = BatteryTelemetry(330, 200, 4200, 90, false),
                mem = MemoryTelemetry(8000, 2500, 5500),
                net = NetworkTelemetry(type = "wifi"),
            ),
        )

        val server = PcServer(
            tokenStore = tokenStore,
            deviceManager = deviceManager,
            telemetryStore = telemetryStore,
            config = config,
        )
        server.start(wait = false)
        try {
            val mcpBackend = HttpMcpCoreBackend(
                baseUrlProvider = { "http://127.0.0.1:$port" },
                tokenProvider = { token },
            )

            // 1. MCP 透過 loopback HTTP 取得裝置列表與遙測（不自啟伺服器、不搶埠）
            val devicesJson = mcpBackend.listDevices().jsonArray
            assertEquals(1, devicesJson.size)
            assertEquals("dev-gw", devicesJson.first().jsonObject["deviceId"]?.jsonPrimitive?.content)

            val telJson = mcpBackend.getDeviceTelemetry("dev-gw", 0).jsonObject
            assertEquals("dev-gw", telJson["deviceId"]?.jsonPrimitive?.content)

            // 2. MCP 入口攔截危險指令
            val mcpEx = assertFailsWith<McpProtocolException> {
                mcpBackend.execShizukuShell("dev-gw", "rm -rf /", 5_000)
            }
            assertEquals(EmbeddedMcpCoreBackend.ERR_SECURITY_BLOCKED, mcpEx.code)

            // 3. CLI / HTTP 閘道入口同樣經 core 層 DangerousCommandFilter 攔截
            val cliGateway = HttpPcClientGateway(configStore = configStore, tokenStore = tokenStore)
            val cliRes = cliGateway.execShell("dev-gw", "rm -rf /", 5_000)
            assertFalse(cliRes.ok)
            assertEquals(ErrorCodes.UNSUPPORTED, cliRes.error?.code)
        } finally {
            server.stop()
        }

        // 4. 伺服器停止後，MCP 閘道回報明確錯誤
        val offlineBackend = HttpMcpCoreBackend(
            baseUrlProvider = { "http://127.0.0.1:$port" },
            tokenProvider = { token },
        )
        val offlineErr = assertFailsWith<McpProtocolException> {
            offlineBackend.listDevices()
        }
        assertTrue(offlineErr.message.contains("無法連線至幻控桌面伺服器"))
    }
}
