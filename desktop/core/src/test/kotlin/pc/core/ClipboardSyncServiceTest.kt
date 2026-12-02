package pc.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EventClipboardChanged
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClipboardSyncServiceTest {

    private class FakeClipboardGateway(
        private val onlineDevices: List<String>,
    ) : SceneCommandGateway {
        val dispatched = mutableListOf<Triple<String, String, JsonObject>>()
        override fun listOnlineDeviceIds(): List<String> = onlineDevices
        override suspend fun dispatch(deviceId: String, cmd: String, args: JsonObject, timeoutMs: Int): CmdResult {
            dispatched += Triple(deviceId, cmd, args)
            return CmdResult("r", "q", deviceId, 0L, cmd, ok = true)
        }
    }

    @Test
    fun suppressesEchoWithin300msAndAllowsAfterWindow() = runTest {
        var now = 1_000L
        val desktopWrites = mutableListOf<String>()
        val gw = FakeClipboardGateway(listOf("dev-1"))
        val sync = ClipboardSyncService(
            gateway = gw,
            writeDesktopClipboard = { desktopWrites += it },
            echoWindowMs = 300L,
            clockMs = { now },
        )

        sync.setEnabled(true)
        assertTrue(sync.onDesktopClipboardChanged("hello world", changeTsMs = 1_000L))
        assertEquals(1, gw.dispatched.count { it.second == CommandRegistry.CLIPBOARD_SET })

        // 150ms 後收到同裝置相同文字的回聲 -> 必須被抑制，不得寫回桌面
        now = 1_150L
        val acceptedEcho = sync.onDeviceClipboardChanged(
            EventClipboardChanged("e1", "dev-1", ts = now, text = "hello world", deviceTs = now),
        )
        assertFalse(acceptedEcho)
        assertTrue(desktopWrites.isEmpty())

        // 超過 300ms 後再收到同文字 -> 允許同步
        now = 1_400L
        val acceptedAfter = sync.onDeviceClipboardChanged(
            EventClipboardChanged("e2", "dev-1", ts = now, text = "hello world", deviceTs = now),
        )
        assertTrue(acceptedAfter)
        assertEquals(listOf("hello world"), desktopWrites)
    }

    @Test
    fun resolvesConflictByLatestTimestampAndStopsWhenDisabled() = runTest {
        var now = 5_000L
        val desktopWrites = mutableListOf<String>()
        val gw = FakeClipboardGateway(listOf("dev-1"))
        val sync = ClipboardSyncService(
            gateway = gw,
            writeDesktopClipboard = { desktopWrites += it },
            echoWindowMs = 300L,
            clockMs = { now },
        )

        sync.setEnabled(true)
        // 桌面端於 ts=5000 變更
        assertTrue(sync.onDesktopClipboardChanged("desktop-text", changeTsMs = 5_000L))

        // 裝置端較舊的時間戳 ts=4900 抵達 -> 被忽略
        now = 5_050L
        assertFalse(
            sync.onDeviceClipboardChanged(
                EventClipboardChanged("e-old", "dev-1", ts = now, text = "older-phone", deviceTs = 4_900L),
            ),
        )
        assertTrue(desktopWrites.isEmpty())

        // 裝置端更新的時間戳 ts=5100 抵達（不同內容）-> 最新者贏
        now = 5_100L
        assertTrue(
            sync.onDeviceClipboardChanged(
                EventClipboardChanged("e-new", "dev-1", ts = now, text = "newer-phone", deviceTs = 5_100L),
            ),
        )
        assertEquals(listOf("newer-phone"), desktopWrites)

        // 關閉同步後不再處理變更
        sync.setEnabled(false)
        assertFalse(sync.onDesktopClipboardChanged("ignored", changeTsMs = 6_000L))
    }
}
