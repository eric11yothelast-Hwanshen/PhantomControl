package pc.shared.protocol

import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CommandRegistryTest {

    @Test
    fun shellExecIsRegistered() {
        assertEquals("shell.exec", CommandRegistry.SHELL_EXEC)
        assertTrue(CommandRegistry.isRegistered(CommandRegistry.SHELL_EXEC))
        assertFalse(CommandRegistry.isRegistered("nonexistent.cmd"))
    }

    @Test
    fun shellExecModelsRoundTrip() {
        val args = ShellExecArgs(command = "dumpsys battery", timeoutMs = 5000)
        val encodedArgs = EnvelopeCodec.json.encodeToString(args)
        assertEquals(args, EnvelopeCodec.json.decodeFromString<ShellExecArgs>(encodedArgs))

        val result = ShellExecResult(exitCode = 0, stdout = "level: 85\n", stderr = "", timedOut = false)
        val encodedResult = EnvelopeCodec.json.encodeToString(result)
        assertEquals(result, EnvelopeCodec.json.decodeFromString<ShellExecResult>(encodedResult))
    }

    @Test
    fun errorCodesMatchSpecification() {
        val expected = setOf(
            "auth_denied",
            "capability_missing",
            "command_timeout",
            "shell_failed",
            "unsupported",
            "protocol_violation",
        )
        assertEquals(expected, ErrorCodes.ALL)
    }
}
