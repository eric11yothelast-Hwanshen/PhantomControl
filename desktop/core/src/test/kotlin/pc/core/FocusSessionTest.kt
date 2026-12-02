package pc.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.GrayscaleSetArgs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FocusSessionTest {

    private class FakeFocusGateway(
        private val devices: List<String>,
    ) : SceneCommandGateway {
        val calls = mutableListOf<Pair<String, GrayscaleSetArgs>>()
        override fun listOnlineDeviceIds(): List<String> = devices
        override suspend fun dispatch(deviceId: String, cmd: String, args: JsonObject, timeoutMs: Int): CmdResult {
            assertEquals(CommandRegistry.GRAYSCALE_SET, cmd)
            val parsed = EnvelopeCodec.json.decodeFromJsonElement<GrayscaleSetArgs>(args)
            calls += deviceId to parsed
            return CmdResult("r", "q", deviceId, 0L, cmd, ok = true)
        }
    }

    @Test
    fun coversFullPomodoroLifecycleIncludingPauseInBreakAndReset() = runTest {
        val gw = FakeFocusGateway(listOf("dev-1", "dev-2"))
        val session = FocusSession(gateway = gw, focusDurationSeconds = 2, breakDurationSeconds = 2)

        assertEquals(FocusPhase.IDLE, session.state.value.phase)

        // 1. 開始專注 -> 兩台裝置皆開啟灰階（附預設相機白名單）
        session.start()
        assertEquals(FocusPhase.FOCUS, session.state.value.phase)
        assertEquals(2, gw.calls.size)
        assertTrue(gw.calls.all { it.second.enabled && "com.android.camera" in it.second.whitelist })

        // 2. 專注倒數結束 -> 進入 BREAK、completedCycles=1、兩台裝置還原彩色
        session.tick()
        assertEquals(1, session.state.value.remainingSeconds)
        session.tick()
        assertEquals(FocusPhase.BREAK, session.state.value.phase)
        assertEquals(1, session.state.value.completedCycles)
        assertEquals(2, session.state.value.remainingSeconds)
        assertEquals(4, gw.calls.size)
        assertFalse(gw.calls[2].second.enabled)
        assertFalse(gw.calls[3].second.enabled)

        // 3. 在 BREAK 階段暫停並確認 tick 不會倒數
        session.pause()
        assertEquals(FocusPhase.PAUSED, session.state.value.phase)
        assertEquals(FocusPhase.BREAK, session.state.value.pausedFromPhase)
        session.tick()
        assertEquals(2, session.state.value.remainingSeconds)

        // 4. 續行 BREAK -> 完成休息自動進入下一輪 FOCUS 並重新灰階
        session.start()
        assertEquals(FocusPhase.BREAK, session.state.value.phase)
        session.tick()
        session.tick()
        assertEquals(FocusPhase.FOCUS, session.state.value.phase)
        assertTrue(gw.calls.last().second.enabled)

        // 5. 重設 -> 回到 IDLE 且還原所有裝置為彩色
        session.reset()
        assertEquals(FocusPhase.IDLE, session.state.value.phase)
        assertEquals(2, session.state.value.remainingSeconds)
        assertFalse(gw.calls.last().second.enabled)
    }
}
