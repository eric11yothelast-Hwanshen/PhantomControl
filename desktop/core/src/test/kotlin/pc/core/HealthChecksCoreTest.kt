package pc.core

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import pc.shared.protocol.BatteryTelemetry
import pc.shared.protocol.CpuCoreTelemetry
import pc.shared.protocol.EventLogcat
import pc.shared.protocol.MemoryTelemetry
import pc.shared.protocol.NetworkTelemetry
import pc.shared.protocol.TelemetryFrame
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HealthChecksCoreTest {

    private fun frame(deviceId: String, ts: Long): TelemetryFrame = TelemetryFrame(
        msgId = "f-$ts",
        deviceId = deviceId,
        ts = ts,
        cpu = listOf(CpuCoreTelemetry(0, 1_500_000, loadPct = 40.0)),
        gpu = null,
        battery = BatteryTelemetry(350, 300, 4100, 85, false),
        mem = MemoryTelemetry(8000, 3000, 5000),
        net = NetworkTelemetry(type = "wifi"),
    )

    @Test
    fun telemetryStoreEnforces300PointCapAndDynamicUpdate() {
        val store = TelemetryStore(realtimeCapacity = 500, trendCapacity = 500)
        assertEquals(TelemetryStore.MAX_POINTS_PER_DEVICE, store.currentRealtimeCapacity)

        for (i in 1..400) {
            store.record(frame("dev-cap", i * 1_000L))
        }
        val history = assertNotNull(store.getHistory("dev-cap"))
        assertEquals(300, history.realtimeFrames.size)
        assertEquals(101_000L, history.realtimeFrames.first().ts)
        assertEquals(400_000L, history.realtimeFrames.last().ts)

        store.updateMaxPoints(100)
        val trimmed = assertNotNull(store.getHistory("dev-cap"))
        assertEquals(100, trimmed.realtimeFrames.size)
        assertEquals(301_000L, trimmed.realtimeFrames.first().ts)
    }

    @Test
    fun logcatBufferDefaultsTo2000LinesRingCap() {
        val buffer = LogcatBuffer()
        assertEquals(2_000, buffer.currentCapacity)
        for (i in 1..2_300) {
            buffer.record(
                EventLogcat(
                    msgId = "l-$i",
                    deviceId = "dev-1",
                    ts = i.toLong(),
                    subscriptionId = "sub-1",
                    level = "I",
                    tag = "Tag",
                    line = "entry-$i",
                ),
            )
        }
        val all = buffer.query(subscriptionId = "sub-1", limit = 5_000)
        assertEquals(2_000, all.size)
        assertEquals("entry-301", all.first().line)
        assertEquals("entry-2300", all.last().line)
    }

    @Test
    fun apiEndpointsRequireTokenAndBlockDangerousCommands() = testApplication {
        val tempDir = Files.createTempDirectory("pc-health-api")
        val tokenStore = TokenStore(tempDir.resolve("token"))
        val token = tokenStore.getOrCreateToken()
        val telemetryStore = TelemetryStore()
        telemetryStore.record(frame("dev-1", 10_000L))

        val server = PcServer(
            tokenStore = tokenStore,
            telemetryStore = telemetryStore,
        )
        application {
            server.configureApplication(this)
        }

        // 未帶 Token 存取 telemetry 與 logcat 應回 401
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/devices/dev-1/telemetry").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/devices/dev-1/logcat").status)

        // 帶合法 Token 可讀取 telemetry
        val telResp = client.get("/api/devices/dev-1/telemetry") {
            header(PcServer.HEADER_TOKEN, token)
        }
        assertEquals(HttpStatusCode.OK, telResp.status)
        assertTrue(telResp.bodyAsText().contains("dev-1"))

        // HTTP API 入口攔截危險指令
        val shellResp = client.post("/api/devices/dev-1/shell") {
            header(PcServer.HEADER_TOKEN, token)
            setBody("""{"command":"rm -rf /"}""")
        }
        assertEquals(HttpStatusCode.OK, shellResp.status)
        assertFalse(shellResp.bodyAsText().contains("\"ok\":true"))
        assertTrue(shellResp.bodyAsText().contains("unsupported"))
    }
}
