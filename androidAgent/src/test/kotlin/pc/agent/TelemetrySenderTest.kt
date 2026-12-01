package pc.agent

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import pc.service.BatteryInfo
import pc.service.CpuCore
import pc.service.GpuInfo
import pc.service.MemInfo
import pc.service.TelemetryResult
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.TelemetryFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TelemetrySenderTest {

    private val sampleResult = TelemetryResult(
        cpuCores = arrayOf(
            CpuCore(core = 0, freqKHz = 1_800_000, loadPct = 32.5),
            CpuCore(core = 1, freqKHz = 2_400_000, loadPct = 64.0),
        ),
        gpu = GpuInfo(freqKHz = 680_000, loadPct = 40.0),
        battery = BatteryInfo(
            tempDeciC = 355,
            currentMa = 450,
            voltageMv = 4050,
            levelPct = 82,
            charging = false,
        ),
        mem = MemInfo(totalMb = 8000, availableMb = 3500),
        netType = "wifi",
        cellularGen = null,
    )

    @Test
    fun toTelemetryFrameMatchesProtocolSchemaAndRoundTrips() {
        val frame = TelemetrySender.toTelemetryFrame(
            result = sampleResult,
            deviceId = "dev-001",
            msgId = "msg-1",
            ts = 123456L,
        )
        assertEquals("dev-001", frame.deviceId)
        assertEquals(2, frame.cpu.size)
        assertEquals(680_000, frame.gpu?.freqKHz)
        assertEquals(355, frame.battery.tempDeciC)
        assertEquals(450, frame.battery.currentMa)
        assertEquals(4500, frame.mem.usedMb)
        assertEquals(3500, frame.mem.availableMb)
        assertEquals("wifi", frame.net.type)

        val decoded = assertIs<TelemetryFrame>(EnvelopeCodec.decode(EnvelopeCodec.encode(frame)))
        assertEquals(frame, decoded)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun senderEmitsWhileConnectedAndPausesWhenDisconnected() = runTest {
        val connState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
        val sent = mutableListOf<TelemetryFrame>()
        val sender = TelemetrySender(
            connectionState = connState,
            deviceIdProvider = { "dev-test" },
            collectTelemetry = { sampleResult },
            sendFrame = { frame ->
                sent += frame
                true
            },
            clockMs = { testScheduler.currentTime },
        )

        sender.start(this)
        runCurrent()
        assertEquals(0, sent.size)

        connState.value = ConnectionState.Connected("0.2.0", 5_000, telemetryIntervalMs = 1_000)
        runCurrent()
        assertEquals(1, sent.size)

        advanceTimeBy(2_100)
        runCurrent()
        assertTrue(sent.size >= 3, "應於 2.1 秒內至少送出 3 幀，實際 ${sent.size}")

        val countBeforeDisconnect = sent.size
        connState.value = ConnectionState.Disconnected
        runCurrent()
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals(countBeforeDisconnect, sent.size, "離線後應暫停推送遙測")

        sender.stop()
    }

    @Test
    fun agentCommandGuardBlocksDangerousVariantsAndAllowsSafeCommands() {
        assertTrue(AgentCommandGuard.isBlocked("rm -rf /"))
        assertTrue(AgentCommandGuard.isBlocked("rm -rf  /"))
        assertTrue(AgentCommandGuard.isBlocked("'rm' \"-rf\" /"))
        assertTrue(AgentCommandGuard.isBlocked("killall system_server"))
        assertTrue(AgentCommandGuard.isBlocked("reboot recovery"))
        assertFalse(AgentCommandGuard.isBlocked("dumpsys battery"))
        assertFalse(AgentCommandGuard.isBlocked("pm list packages"))
    }
}
