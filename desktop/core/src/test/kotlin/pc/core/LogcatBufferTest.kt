package pc.core

import pc.shared.protocol.EventLogcat
import kotlin.test.Test
import kotlin.test.assertEquals

class LogcatBufferTest {

    @Test
    fun enforcesRingBufferCapacityAndSupportsFilteredQuery() {
        val buffer = LogcatBuffer(capacityPerSubscription = 5)
        for (i in 1..8) {
            val level = if (i % 2 == 0) "E" else "I"
            buffer.record(
                EventLogcat(
                    msgId = "m-$i",
                    deviceId = "dev-1",
                    ts = i.toLong(),
                    subscriptionId = "sub-1",
                    level = level,
                    tag = if (level == "E") "AndroidRuntime" else "InfoTag",
                    line = "line-$i",
                ),
            )
        }

        val all = buffer.query(subscriptionId = "sub-1", limit = 100)
        assertEquals(5, all.size)
        assertEquals(listOf("line-4", "line-5", "line-6", "line-7", "line-8"), all.map { it.line })

        val errorsOnly = buffer.query(subscriptionId = "sub-1", minLevel = "E", keyword = "AndroidRuntime")
        assertEquals(listOf("line-4", "line-6", "line-8"), errorsOnly.map { it.line })

        buffer.clear("sub-1")
        assertEquals(0, buffer.query(subscriptionId = "sub-1").size)
    }
}
