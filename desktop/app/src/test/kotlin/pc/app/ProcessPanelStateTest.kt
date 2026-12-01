package pc.app

import pc.shared.protocol.ProcessMemoryEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ProcessPanelStateTest {

    private val sampleList = listOf(
        ProcessMemoryEntry("com.alpha.app", 200, 120.0, 60.0),
        ProcessMemoryEntry("com.chrome.browser", 100, 450.0, 220.0),
        ProcessMemoryEntry("com.beta.service", 300, 80.0, 40.0),
    )

    @Test
    fun filtersAndSortsByColumnsCorrectly() {
        val byRssDesc = ProcessTableFilter.apply(sampleList, "", ProcessSortColumn.RSS, ascending = false)
        assertEquals(listOf("com.chrome.browser", "com.alpha.app", "com.beta.service"), byRssDesc.map { it.packageName })

        val byPkgAsc = ProcessTableFilter.apply(sampleList, "", ProcessSortColumn.PACKAGE, ascending = true)
        assertEquals(listOf("com.alpha.app", "com.beta.service", "com.chrome.browser"), byPkgAsc.map { it.packageName })

        val searched = ProcessTableFilter.apply(sampleList, "chrome", ProcessSortColumn.PID, ascending = true)
        assertEquals(1, searched.size)
        assertEquals(100, searched.first().pid)
    }

    @Test
    fun destructiveConfirmationStateMachineHandlesRequestCancelAndConfirm() {
        var state = ConfirmationFlowState()
        assertNull(state.pendingAction)

        // 1. 要求強制停止後取消
        state = state.request(DestructiveProcessAction.ForceStop("com.example.a"))
        assertIs<DestructiveProcessAction.ForceStop>(state.pendingAction)
        state = state.cancel()
        assertNull(state.pendingAction)
        assertEquals(0, state.confirmedHistory.size)

        // 2. 要求剝奪權限後確認
        val revoke = DestructiveProcessAction.RevokeBackgroundAndWakeLock("com.example.b")
        state = state.request(revoke)
        val (next, confirmed) = state.confirm()
        state = next
        assertNull(state.pendingAction)
        assertEquals(revoke, confirmed)
        assertEquals(listOf<DestructiveProcessAction>(revoke), state.confirmedHistory)

        // 3. 再次 confirm 空狀態回傳 null
        val (_, emptyConfirm) = state.confirm()
        assertNull(emptyConfirm)
    }
}
