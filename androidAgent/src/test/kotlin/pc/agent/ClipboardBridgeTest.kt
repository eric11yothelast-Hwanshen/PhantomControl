package pc.agent

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import pc.service.ClipboardResult
import pc.service.ShellResult
import pc.shared.protocol.ClipboardGetResult
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ClipboardBridgeTest {

    @Test
    fun executesClipboardSetGetAndSetListenerThroughFakeBinderBridge() = runTest {
        var currentText = ""
        var listenerEnabled = false

        val fakeBridge = object : AgentClipboardBridge {
            override fun setClipboard(text: String): ClipboardResult {
                currentText = text
                return ClipboardResult(ok = true, text = text)
            }

            override fun getClipboard(): ClipboardResult =
                ClipboardResult(ok = true, text = currentText)

            override fun setListenerEnabled(enabled: Boolean): Boolean {
                listenerEnabled = enabled
                return true
            }
        }

        val executor = AgentCommandExecutor(
            execShell = { _, _ -> ShellResult(0, "", "", false) },
            clipboardBridge = fakeBridge,
        )

        val setRes = executor.execute(
            CmdRequest("c1", "d1", 1L, CommandRegistry.CLIPBOARD_SET, buildJsonObject { put("text", "你好幻控") }),
            "d1",
        )
        assertTrue(setRes.ok)
        assertEquals("你好幻控", currentText)

        val getRes = executor.execute(
            CmdRequest("c2", "d1", 2L, CommandRegistry.CLIPBOARD_GET),
            "d1",
        )
        assertTrue(getRes.ok)
        val parsed = EnvelopeCodec.json.decodeFromJsonElement<ClipboardGetResult>(assertNotNull(getRes.data))
        assertEquals("你好幻控", parsed.text)

        val onRes = executor.execute(
            CmdRequest("c3", "d1", 3L, CommandRegistry.CLIPBOARD_SET_LISTENER, buildJsonObject { put("enabled", true) }),
            "d1",
        )
        assertTrue(onRes.ok)
        assertTrue(listenerEnabled)

        val offRes = executor.execute(
            CmdRequest("c4", "d1", 4L, CommandRegistry.CLIPBOARD_SET_LISTENER, buildJsonObject { put("enabled", false) }),
            "d1",
        )
        assertTrue(offRes.ok)
        assertFalse(listenerEnabled)
    }
}
