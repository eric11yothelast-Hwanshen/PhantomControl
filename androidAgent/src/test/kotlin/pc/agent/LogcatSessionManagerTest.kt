package pc.agent

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import pc.shared.protocol.EventLogcat
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogcatSessionManagerTest {

    @Test
    fun parsesStandardLogcatLinesAndMultilineStacktraces() {
        val header = LogcatLineParser.parseLine("12-01 14:30:12.345 E/AndroidRuntime( 1234): FATAL EXCEPTION: main")
        assertEquals("12-01 14:30:12.345", header.timestamp)
        assertEquals("E", header.level)
        assertEquals("AndroidRuntime", header.tag)
        assertEquals("FATAL EXCEPTION: main", header.message)

        val stackLine = LogcatLineParser.parseLine(
            "    at com.example.App.crash(App.kt:42)",
            previousLevel = header.level,
            previousTag = header.tag,
        )
        assertEquals("E", stackLine.level)
        assertEquals("AndroidRuntime", stackLine.tag)
        assertTrue(LogcatLineParser.matchesFilter(stackLine, minLevel = "W", keyword = "App.kt"))
        assertFalse(LogcatLineParser.matchesFilter(stackLine, minLevel = "F", keyword = null))
    }

    @Test
    fun throttlesBatchesAndKillsProcessOnUnsubscribeAndUnsubscribeAll() = runBlocking {
        val emitted = CopyOnWriteArrayList<EventLogcat>()
        val destroyed = AtomicBoolean(false)

        val pipedOut = PipedOutputStream()
        val pipedIn = PipedInputStream(pipedOut, 64 * 1024)

        val fakeProcess = object : ManagedLogcatProcess {
            override val inputStream: InputStream = pipedIn
            override fun destroy() {
                destroyed.set(true)
                runCatching { pipedOut.close() }
                runCatching { pipedIn.close() }
            }
        }

        val manager = LogcatSessionManager(
            sendEvent = { evt ->
                emitted += evt
                true
            },
            processFactory = { fakeProcess },
            throttleWindowMs = 50L,
            maxLinesPerBatch = 10,
        )

        val subId = manager.subscribe(deviceId = "dev-log", minLevel = "W", filter = null)
        assertEquals(1, manager.activeCount)

        // 寫入 15 行（含被過濾的 D 行與通過的 E/W 行）
        val sb = StringBuilder()
        repeat(5) { sb.append("12-01 10:00:00.${"%03d".format(it)} D/Noise(  100): debug $it\n") }
        repeat(15) { sb.append("12-01 10:00:00.${"%03d".format(100 + it)} E/AndroidRuntime(  100): FATAL EXCEPTION $it\n") }
        pipedOut.write(sb.toString().toByteArray(StandardCharsets.UTF_8))
        pipedOut.flush()

        // 等待兩個節流窗口收完 15 行
        var waited = 0
        while (emitted.size < 15 && waited < 2000) {
            delay(50)
            waited += 50
        }
        assertEquals(15, emitted.size)
        assertTrue(emitted.all { it.level == "E" && it.subscriptionId == subId })

        // 退訂後進程必被銷毀
        assertTrue(manager.unsubscribe(subId))
        assertEquals(0, manager.activeCount)
        assertTrue(destroyed.get(), "退訂後應立即 kill 進程")

        // 測試 unsubscribeAll
        val destroyed2 = AtomicBoolean(false)
        val manager2 = LogcatSessionManager(
            sendEvent = { true },
            processFactory = {
                object : ManagedLogcatProcess {
                    override val inputStream: InputStream = ByteArrayInputStream(ByteArray(0))
                    override fun destroy() {
                        destroyed2.set(true)
                    }
                }
            },
        )
        manager2.subscribe("dev-log")
        assertEquals(1, manager2.activeCount)
        manager2.unsubscribeAll()
        assertEquals(0, manager2.activeCount)
        assertTrue(destroyed2.get())
    }
}
