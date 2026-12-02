package pc.agent

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import pc.service.ShellResult
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.ErrorCodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaKeyInterpreterTest {

    @Test
    fun detectsSingleClickDoubleClickAndLongPressWithInjectedClock() {
        var now = 1_000L
        val interpreter = MediaKeyInterpreter(
            doubleClickWindowMs = 500L,
            longPressThresholdMs = 1_000L,
            clockMs = { now },
        )

        // 1. 單擊（短按後超過 500ms flush）
        assertNull(interpreter.onKeyDown("KEYCODE_MEDIA_PLAY_PAUSE"))
        now += 100L
        assertNull(interpreter.onKeyUp("KEYCODE_MEDIA_PLAY_PAUSE"))
        now += 300L
        assertNull(interpreter.flushPending())
        now += 250L
        val single = interpreter.flushPending()
        assertNotNull(single)
        assertEquals(KeyGesture.SINGLE_CLICK, single.gesture)

        // 2. 雙擊（兩次短按間隔 <= 500ms）
        assertNull(interpreter.onKeyDown("KEYCODE_MEDIA_PLAY_PAUSE"))
        now += 80L
        assertNull(interpreter.onKeyUp("KEYCODE_MEDIA_PLAY_PAUSE"))
        now += 200L
        assertNull(interpreter.onKeyDown("KEYCODE_MEDIA_PLAY_PAUSE"))
        now += 80L
        val dbl = interpreter.onKeyUp("KEYCODE_MEDIA_PLAY_PAUSE")
        assertNotNull(dbl)
        assertEquals(KeyGesture.DOUBLE_CLICK, dbl.gesture)

        // 3. 長按（按住 >= 1000ms）
        assertNull(interpreter.onKeyDown("KEYCODE_MEDIA_PLAY_PAUSE"))
        now += 1_050L
        val longPress = interpreter.onKeyUp("KEYCODE_MEDIA_PLAY_PAUSE")
        assertNotNull(longPress)
        assertEquals(KeyGesture.LONG_PRESS, longPress.gesture)
    }

    @Test
    fun agentInputKeyAllowsSafeKeyAndBlocksPowerKey() = runTest {
        val executed = mutableListOf<String>()
        val executor = AgentCommandExecutor(
            execShell = { cmd, _ ->
                executed += cmd
                ShellResult(0, "", "", false)
            },
        )

        val volUp = executor.execute(
            CmdRequest("1", "d1", 1L, CommandRegistry.INPUT_KEY, buildJsonObject { put("keyCode", "KEYCODE_VOLUME_UP") }),
            "d1",
        )
        assertTrue(volUp.ok)
        assertEquals(listOf("input keyevent 24"), executed)

        val power = executor.execute(
            CmdRequest("2", "d1", 2L, CommandRegistry.INPUT_KEY, buildJsonObject { put("keyCode", "KEYCODE_POWER") }),
            "d1",
        )
        assertFalse(power.ok)
        assertEquals(ErrorCodes.UNSUPPORTED, power.error?.code)
        assertEquals(1, executed.size, "KEYCODE_POWER 不得送達 shell")
    }
}
