package pc.app

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ForegroundProcessWatcherTest {

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun triggersOnMatchingProcessAndClearsWhenLeft() = runTest {
        var foreground: String? = "explorer.exe"
        val provider = object : ForegroundProcessProvider {
            override fun currentForegroundProcessName(): String? = foreground
        }
        val watcher = ForegroundProcessWatcher(provider = provider, pollIntervalMs = 2_000L)
        val events = mutableListOf<String?>()

        watcher.start(
            scope = this,
            watchProcessNames = { listOf("idea64.exe", "code.exe") },
            isEnabled = { true },
            onMatchChanged = { events += it },
        )

        runCurrent()
        assertEquals("explorer.exe", watcher.currentProcess.value)
        assertEquals(emptyList<String?>(), events)

        foreground = "IDEA64.EXE"
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(listOf<String?>("idea64.exe"), events)

        foreground = "chrome.exe"
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(listOf<String?>("idea64.exe", null), events)

        watcher.stop()
    }
}
