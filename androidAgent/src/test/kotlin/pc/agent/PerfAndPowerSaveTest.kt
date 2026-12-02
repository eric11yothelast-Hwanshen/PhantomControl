package pc.agent

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import pc.service.BatteryInfo
import pc.service.MemInfo
import pc.service.TelemetryResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PerfAndPowerSaveTest {

    @Test
    fun screenOffPowerSaveMultipliesIntervalByThreeWhenFgsOff() {
        // Default ON + screen off + FGS off => 3x
        assertEquals(
            6_000L,
            PowerSavePolicy.effectiveIntervalMs(
                baseIntervalMs = 2_000L,
                screenOff = true,
                foregroundServiceEnabled = false,
                powerSaveEnabled = true,
            ),
        )
        // Screen on => 1x
        assertEquals(
            2_000L,
            PowerSavePolicy.effectiveIntervalMs(
                baseIntervalMs = 2_000L,
                screenOff = false,
                foregroundServiceEnabled = false,
                powerSaveEnabled = true,
            ),
        )
        // FGS on => 1x (user explicitly requested continuous keep-alive)
        assertEquals(
            2_000L,
            PowerSavePolicy.effectiveIntervalMs(
                baseIntervalMs = 2_000L,
                screenOff = true,
                foregroundServiceEnabled = true,
                powerSaveEnabled = true,
            ),
        )
        // Power save disabled => 1x
        assertEquals(
            2_000L,
            PowerSavePolicy.effectiveIntervalMs(
                baseIntervalMs = 2_000L,
                screenOff = true,
                foregroundServiceEnabled = false,
                powerSaveEnabled = false,
            ),
        )
    }

    @Test
    fun telemetrySenderUsesTripleIntervalDuringScreenOffPowerSave() = runTest {
        val connFlow = MutableStateFlow<ConnectionState>(
            ConnectionState.Connected(serverVersion = "0.2.0", heartbeatMs = 5_000, telemetryIntervalMs = 2_000),
        )
        var screenOff = false
        val recordedDelays = mutableListOf<Long>()
        val sender = TelemetrySender(
            connectionState = connFlow,
            deviceIdProvider = { "dev-1" },
            collectTelemetry = {
                TelemetryResult(
                    cpuCores = emptyArray(),
                    gpu = null,
                    battery = BatteryInfo(350, 100, 4100, 80, false),
                    mem = MemInfo(8000, 4000),
                    netType = "wifi",
                    cellularGen = null,
                )
            },
            sendFrame = { true },
            clockMs = { 1_000L },
            delayFn = { ms ->
                recordedDelays += ms
                delay(1)
            },
            intervalOverrideMsProvider = {
                PowerSavePolicy.effectiveIntervalMs(
                    baseIntervalMs = 2_000L,
                    screenOff = screenOff,
                    foregroundServiceEnabled = false,
                    powerSaveEnabled = true,
                )
            },
        )

        sender.start(backgroundScope)
        runCurrent()
        assertEquals(2_000L, recordedDelays.first())

        screenOff = true
        advanceTimeBy(10)
        runCurrent()
        assertTrue(recordedDelays.any { it == 6_000L })

        sender.stop()
    }

    @Test
    fun mdnsDiscoveryStopsImmediatelyOnTimeoutStopSearchAndFirstFound() = runTest {
        var stopCount = 0
        var capturedOnFound: ((DiscoveredServer) -> Unit)? = null
        val fakeBackend = object : MdnsDiscoveryBackend {
            override fun startDiscovery(
                serviceType: String,
                onFound: (DiscoveredServer) -> Unit,
                onLost: (serviceName: String) -> Unit,
                onError: (String) -> Unit,
            ) {
                capturedOnFound = onFound
            }

            override fun stopDiscovery() {
                stopCount += 1
            }
        }

        // 1. stopOnFirstFound = true stops backend immediately upon first discovered server
        val fastController = MdnsDiscoveryController(
            backend = fakeBackend,
            timeoutMs = 10_000L,
            stopOnFirstFound = true,
        )
        fastController.startSearch(backgroundScope)
        val stopsAfterStart = stopCount
        capturedOnFound?.invoke(DiscoveredServer("pc-1", "MyPC", "192.168.1.10", 48071))
        assertEquals(stopsAfterStart + 1, stopCount)
        assertIs<DiscoveryState.Completed>(fastController.state.value)

        // 2. Manual stopSearch stops backend immediately
        val manualController = MdnsDiscoveryController(
            backend = fakeBackend,
            timeoutMs = 10_000L,
            stopOnFirstFound = false,
        )
        manualController.startSearch(backgroundScope)
        val stopsBeforeManual = stopCount
        manualController.stopSearch()
        assertEquals(stopsBeforeManual + 1, stopCount)
        assertIs<DiscoveryState.Idle>(manualController.state.value)

        // 3. Timeout stops backend automatically
        val timeoutController = MdnsDiscoveryController(
            backend = fakeBackend,
            timeoutMs = 1_000L,
            stopOnFirstFound = false,
        )
        timeoutController.startSearch(backgroundScope)
        val stopsBeforeTimeout = stopCount
        advanceTimeBy(1_500L)
        runCurrent()
        assertEquals(stopsBeforeTimeout + 1, stopCount)
        assertIs<DiscoveryState.TimedOut>(timeoutController.state.value)
    }
}
