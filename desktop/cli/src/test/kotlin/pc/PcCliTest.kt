package pc

import com.github.ajalt.clikt.testing.test
import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.core.PcClientGateway
import pc.core.ServerNotRunningException
import pc.shared.protocol.CmdErrorDetail
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.ErrorCodes
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PcCliTest {

    private val sampleDevices = listOf(
        DeviceSnapshot(
            deviceId = "dev-pixel",
            deviceInfo = DeviceInfo(
                model = "Pixel 9",
                brand = "Google",
                androidVersion = "15",
                sdkInt = 35,
                screenSize = "1080x2400",
                isTablet = false,
                batteryCapacityMah = 4700,
            ),
            capabilities = listOf("shell"),
            lastPongMs = 1733060000000L,
            status = DeviceStatus.ONLINE,
        ),
        DeviceSnapshot(
            deviceId = "dev-tab",
            deviceInfo = DeviceInfo(
                model = "Galaxy Tab S9",
                brand = "Samsung",
                androidVersion = "14",
                sdkInt = 34,
                screenSize = "1600x2560",
                isTablet = true,
                batteryCapacityMah = 8400,
            ),
            capabilities = listOf("shell"),
            lastPongMs = 1733060000000L,
            status = DeviceStatus.OFFLINE,
        ),
    )

    private class FakeGateway(
        private val devices: List<DeviceSnapshot> = emptyList(),
        private val serverRunning: Boolean = true,
        private val token: String = "ephemeral-${UUID.randomUUID()}",
        private val port: Int = 48071,
        private val shellHandler: (String, String, Int) -> CmdResult = { deviceId, _, _ ->
            CmdResult(
                msgId = "m",
                replyTo = "r",
                deviceId = deviceId,
                ts = 1L,
                cmd = CommandRegistry.SHELL_EXEC,
                ok = true,
                exitCode = 0,
                stdout = "ok\n",
                stderr = "",
            )
        },
    ) : PcClientGateway {
        override suspend fun listDevices(): List<DeviceSnapshot> {
            if (!serverRunning) throw ServerNotRunningException()
            return devices
        }

        override suspend fun execShell(deviceId: String, command: String, timeoutMs: Int): CmdResult {
            if (!serverRunning) throw ServerNotRunningException()
            return shellHandler(deviceId, command, timeoutMs)
        }

        override fun getTokenAndPort(): Pair<String, Int> = token to port
    }

    @Test
    fun devicesSubcommandPrintsFormattedTable() {
        val cli = PcCli(FakeGateway(devices = sampleDevices))
        val result = cli.test("devices")
        assertEquals(0, result.statusCode)
        assertTrue(result.stdout.contains("dev-pixel"))
        assertTrue(result.stdout.contains("Google Pixel 9"))
        assertTrue(result.stdout.contains("線上"))
        assertTrue(result.stdout.contains("dev-tab"))
        assertTrue(result.stdout.contains("離線"))
    }

    @Test
    fun shellSubcommandOutputsStdoutAndExitCode() {
        val cli = PcCli(
            FakeGateway { deviceId, command, _ ->
                assertEquals("dev-pixel", deviceId)
                assertEquals("dumpsys battery", command)
                CmdResult(
                    msgId = "m1",
                    replyTo = "r1",
                    deviceId = deviceId,
                    ts = 1L,
                    cmd = CommandRegistry.SHELL_EXEC,
                    ok = true,
                    exitCode = 0,
                    stdout = "level: 88\n",
                    stderr = "",
                )
            },
        )
        val result = cli.test(listOf("shell", "dev-pixel", "dumpsys", "battery"))
        assertEquals(0, result.statusCode)
        assertEquals("level: 88\n", result.stdout)
        assertEquals("", result.stderr)
    }

    @Test
    fun shellSubcommandPropagatesNonZeroExitCodeAndStderr() {
        val cli = PcCli(
            FakeGateway { deviceId, _, _ ->
                CmdResult(
                    msgId = "m2",
                    replyTo = "r2",
                    deviceId = deviceId,
                    ts = 1L,
                    cmd = CommandRegistry.SHELL_EXEC,
                    ok = false,
                    exitCode = 42,
                    stdout = "",
                    stderr = "command failed\n",
                    error = CmdErrorDetail(ErrorCodes.SHELL_FAILED, "exit 42"),
                )
            },
        )
        val result = cli.test(listOf("shell", "dev-pixel", "false"))
        assertEquals(42, result.statusCode)
        assertTrue(result.stderr.contains("command failed"))
    }

    @Test
    fun shellSubcommandReportsTimeoutWithNonZeroExitCode() {
        val cli = PcCli(
            FakeGateway { deviceId, _, _ ->
                CmdResult(
                    msgId = "m3",
                    replyTo = "r3",
                    deviceId = deviceId,
                    ts = 1L,
                    cmd = CommandRegistry.SHELL_EXEC,
                    ok = false,
                    error = CmdErrorDetail(ErrorCodes.COMMAND_TIMEOUT, "超過 1000ms"),
                )
            },
        )
        val result = cli.test(listOf("shell", "dev-pixel", "sleep", "30"))
        assertEquals(124, result.statusCode)
        assertTrue(result.stderr.contains("逾時"))
    }

    @Test
    fun tokenSubcommandDisplaysTokenAndPort() {
        val dynamicToken = "tok-${UUID.randomUUID()}"
        val cli = PcCli(FakeGateway(token = dynamicToken, port = 48071))
        val result = cli.test("token")
        assertEquals(0, result.statusCode)
        assertTrue(result.stdout.contains(dynamicToken))
        assertTrue(result.stdout.contains("48071"))
    }

    @Test
    fun serverNotRunningShowsHelpfulPrompt() {
        val cli = PcCli(FakeGateway(serverRunning = false))
        val devicesRes = cli.test("devices")
        assertEquals(1, devicesRes.statusCode)
        assertTrue(devicesRes.stderr.contains("啟動桌面 App"))

        val shellRes = cli.test(listOf("shell", "dev-pixel", "echo", "hi"))
        assertEquals(1, shellRes.statusCode)
        assertTrue(shellRes.stderr.contains("啟動桌面 App"))
    }
}
