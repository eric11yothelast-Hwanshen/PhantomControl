package pc.agent

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import pc.agent.ui.AgentThemeMode
import pc.service.BatteryInfo
import pc.service.MemInfo
import pc.service.TelemetryResult
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AgentSettingsAndFgsTest {

    @Test
    fun preferencesStorePersistsAndResetsAllFields() = runTest {
        val tempDir = Files.createTempDirectory("pc-agent-prefs").toFile()
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(tempDir, "agent.preferences_pb") },
        )
        val store = AgentPreferencesStore(dataStore)

        val initial = store.preferencesFlow.first()
        assertEquals(AppLanguageMode.SYSTEM, initial.languageMode)
        assertEquals(AgentThemeMode.DARK, initial.themeMode)
        assertTrue(initial.dynamicColor)
        assertEquals(2, initial.telemetryIntervalSec)
        assertEquals(5, initial.heartbeatIntervalSec)
        assertTrue(initial.autoReconnect)
        assertFalse(initial.keepAliveForegroundService)
        assertTrue(initial.clipboardReportEnabled)
        assertTrue(initial.bluetoothMediaKeyEnabled)
        assertEquals(1.0f, initial.fontScale)
        assertFalse(initial.reduceMotion)
        assertEquals(16, initial.cardCornerDp)
        assertTrue(initial.connectionNotificationEnabled)
        assertTrue(initial.hapticFeedbackEnabled)
        assertTrue(initial.autoCheckUpdate)
        assertEquals("stable", initial.updateChannel)

        val modified = initial.copy(
            languageMode = AppLanguageMode.EN,
            themeMode = AgentThemeMode.LIGHT,
            telemetryIntervalSec = 10,
            keepAliveForegroundService = true,
            fontScale = 1.3f,
            cardCornerDp = 8,
            reduceMotion = true,
            updateChannel = "beta",
        )
        store.save(modified)

        val reloaded = store.preferencesFlow.first()
        assertEquals(AppLanguageMode.EN, reloaded.languageMode)
        assertEquals(AgentThemeMode.LIGHT, reloaded.themeMode)
        assertEquals(10, reloaded.telemetryIntervalSec)
        assertTrue(reloaded.keepAliveForegroundService)
        assertEquals(1.3f, reloaded.fontScale)
        assertEquals(8, reloaded.cardCornerDp)
        assertTrue(reloaded.reduceMotion)
        assertEquals("beta", reloaded.updateChannel)

        store.resetDefaults()
        val afterReset = store.preferencesFlow.first()
        assertEquals(2, afterReset.telemetryIntervalSec)
        assertFalse(afterReset.keepAliveForegroundService)
        assertEquals(16, afterReset.cardCornerDp)
    }

    @Test
    fun foregroundServiceStateMachineTransitionsCleanly() {
        val sm = ForegroundServiceStateMachine()
        assertIs<ForegroundServiceState.Stopped>(sm.state.value)

        sm.onStartSucceeded("Connected")
        val running = assertIs<ForegroundServiceState.Running>(sm.state.value)
        assertEquals("Connected", running.statusText)

        sm.onStatusUpdated("Reconnecting")
        val updated = assertIs<ForegroundServiceState.Running>(sm.state.value)
        assertEquals("Reconnecting", updated.statusText)

        sm.onStopped()
        assertIs<ForegroundServiceState.Stopped>(sm.state.value)

        sm.onStartFailed("ForegroundServiceStartNotAllowedException")
        val failed = assertIs<ForegroundServiceState.StartFailed>(sm.state.value)
        assertTrue(failed.reason.contains("ForegroundServiceStartNotAllowedException"))
    }

    @Test
    fun telemetrySenderAppliesDynamicIntervalOverrideImmediately() = runTest {
        val connFlow = MutableStateFlow<ConnectionState>(
            ConnectionState.Connected(serverVersion = "0.2.0", heartbeatMs = 5_000, telemetryIntervalMs = 2_000),
        )
        var overrideMs = 2_000L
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
            clockMs = { 1000L },
            delayFn = { ms ->
                recordedDelays += ms
                if (recordedDelays.size == 1) {
                    overrideMs = 10_000L
                    kotlinx.coroutines.delay(1)
                } else {
                    connFlow.value = ConnectionState.Disconnected
                    kotlinx.coroutines.delay(1)
                }
            },
            intervalOverrideMsProvider = { overrideMs },
        )

        sender.start(backgroundScope)
        advanceTimeBy(10)
        runCurrent()
        sender.stop()

        assertEquals(listOf(2_000L, 10_000L), recordedDelays)
    }
}
