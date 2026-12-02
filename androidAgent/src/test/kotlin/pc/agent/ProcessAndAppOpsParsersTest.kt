package pc.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProcessAndAppOpsParsersTest {

    @Test
    fun parsesMeminfoCheckinFixtureSortedByRssDescending() {
        val fixture = """
            time,12345678,12345678
            proc,pers,system,1001,102400,2048,204800,N/A,e
            proc,fore,com.android.chrome,5432,153600,10240,409600,N/A,e
            proc,cached,com.example.idle,9999,20480,0,51200,N/A,e
            proc,bad,broken_pid,not_a_number,100,0,200,N/A,e
            total,12000000,8000000
        """.trimIndent()

        val result = ProcessAndAppOpsParsers.parseMeminfoCheckin(fixture)
        assertEquals(3, result.size)
        assertEquals("com.android.chrome", result[0].packageName)
        assertEquals(5432, result[0].pid)
        assertEquals(400.0, result[0].rssMb)
        assertEquals(150.0, result[0].pssMb)

        assertEquals("system", result[1].packageName)
        assertEquals(200.0, result[1].rssMb)

        assertEquals("com.example.idle", result[2].packageName)
        assertEquals(50.0, result[2].rssMb)
    }

    @Test
    fun parsesAppOpsGetFixtureAndHandlesEmptyOutput() {
        val fixture = """
            Uid mode: RUN_IN_BACKGROUND: ignore; rejectTime=+2m15s ago
            WAKE_LOCK: allow; time=+5s ago; duration=+120ms
            COARSE_LOCATION: foreground; time=+10m ago
        """.trimIndent()

        val ops = ProcessAndAppOpsParsers.parseAppOpsGet(fixture)
        assertEquals(3, ops.size)
        assertEquals("ignore", ops.first { it.op == "RUN_IN_BACKGROUND" }.mode)
        assertEquals("allow", ops.first { it.op == "WAKE_LOCK" }.mode)
        assertEquals("foreground", ops.first { it.op == "COARSE_LOCATION" }.mode)

        assertTrue(ProcessAndAppOpsParsers.parseAppOpsGet("No operations.").isEmpty())
    }
}
