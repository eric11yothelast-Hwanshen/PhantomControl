package pc.service

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersistentShellTest {

    @Test
    fun parseSentinelLineExtractsExitCode() {
        val sentinel = "abc123"
        assertEquals(0, PersistentShell.parseSentinelLine("__PC_DONE_0_abc123", sentinel))
        assertEquals(127, PersistentShell.parseSentinelLine("__PC_DONE_127_abc123", sentinel))
        assertNull(PersistentShell.parseSentinelLine("__PC_DONE_0_other", sentinel))
        assertNull(PersistentShell.parseSentinelLine("hello world", sentinel))
    }

    @Test
    fun readUntilSentinelFakeStreamParsesOutputAndExitCode() {
        val sentinel = "tok001"
        val fakeOutput = "line1\nline2\n__PC_DONE_42_$sentinel\nignored trailing\n"
        val stream = ByteArrayInputStream(fakeOutput.toByteArray(StandardCharsets.UTF_8))

        val result = PersistentShell.readUntilSentinel(stream, sentinel)
        assertEquals(42, result.exitCode)
        assertEquals("line1\nline2\n", result.output)
        assertFalse(result.truncated)
    }

    @Test
    fun readUntilSentinelFakeStreamTruncatesAtMaxBytes() {
        val sentinel = "tok002"
        val cap = 64
        val bigLine = "A".repeat(100)
        val fakeOutput = "$bigLine\nmore data\n__PC_DONE_0_$sentinel\n"
        val stream = ByteArrayInputStream(fakeOutput.toByteArray(StandardCharsets.UTF_8))

        val result = PersistentShell.readUntilSentinel(stream, sentinel, maxBytes = cap)
        assertEquals(0, result.exitCode)
        assertTrue(result.truncated)
        assertTrue(result.output.toByteArray(StandardCharsets.UTF_8).size <= cap)
    }

    @Test
    fun persistentShellExecEchoAndReuse() {
        PersistentShell(shellBinary = "/bin/sh").use { shell ->
            val r1 = shell.exec("echo hi", 5_000)
            assertFalse(r1.timedOut)
            assertEquals(0, r1.exitCode)
            assertEquals("hi\n", r1.stdout)
            assertEquals("", r1.stderr)

            val r2 = shell.exec("echo err_msg >&2; (exit 7)", 5_000)
            assertFalse(r2.timedOut)
            assertEquals(7, r2.exitCode)
            assertEquals("", r2.stdout)
            assertEquals("err_msg\n", r2.stderr)
        }
    }

    @Test
    fun persistentShellTimeoutKillsAndRecovers() {
        PersistentShell(shellBinary = "/bin/sh").use { shell ->
            val timedOut = shell.exec("sleep 30", 500)
            assertTrue(timedOut.timedOut)

            val recovered = shell.exec("echo recovered", 5_000)
            assertFalse(recovered.timedOut)
            assertEquals(0, recovered.exitCode)
            assertEquals("recovered\n", recovered.stdout)
        }
    }

    @Test
    fun persistentShellTruncatesLargeStdoutAndAnnotatesStderr() {
        PersistentShell(shellBinary = "/bin/sh", maxStdoutBytes = 128).use { shell ->
            val res = shell.exec("head -c 512 /dev/zero | tr '\\0' 'x'; echo", 5_000)
            assertFalse(res.timedOut)
            assertEquals(0, res.exitCode)
            assertTrue(res.stdout.toByteArray(StandardCharsets.UTF_8).size <= 128)
            assertTrue(res.stderr.contains(PersistentShell.TRUNCATION_NOTICE))
        }
    }
}
