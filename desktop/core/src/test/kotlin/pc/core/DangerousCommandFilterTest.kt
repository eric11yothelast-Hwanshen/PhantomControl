package pc.core

import kotlinx.coroutines.test.runTest
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.ErrorCodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DangerousCommandFilterTest {

    @Test
    fun blocksAllRequiredDangerousPatternsAndBypassVariants() {
        val logs = mutableListOf<String>()
        val filter = DangerousCommandFilter(logger = { logs += it })

        val blockedCommands = listOf(
            "rm -rf /",
            "rm -rf /*",
            "rm -rf  /",
            "rm   -r   -f   /",
            "'rm' \"-rf\" /",
            "r\\m -rf /",
            "rm -fr /system",
            "rm --recursive --force /data",
            "echo hi && rm -rf /",
            "echo hi; rm -rf  /",
            "mkfs.ext4 /dev/block/sda1",
            "format /data",
            "reboot recovery",
            "reboot bootloader",
            "fastboot erase userdata",
            "shutdown -h now",
            "poweroff",
            "svc power shutdown",
            "brick device",
            "dd if=/dev/zero of=/dev/block/bootdevice",
            "killall system_server",
            "pkill -9 system_server",
            "mount -o remount,rw /system",
            "echo ro.debuggable=1 > /system/build.prop",
            "cp /sdcard/x /system/bin/x",
            "tee /system/etc/hosts",
        )

        for (cmd in blockedCommands) {
            val decision = filter.check(cmd)
            assertFalse(decision.allowed, "危險指令應被攔截：$cmd")
        }
        assertEquals(blockedCommands.size, logs.size)
    }

    @Test
    fun allowsNormalDiagnosticAndManagementCommands() {
        val filter = DangerousCommandFilter(logger = {})
        val safeCommands = listOf(
            "dumpsys battery",
            "dumpsys meminfo --checkin",
            "cat /proc/meminfo",
            "pm list packages",
            "pm trim-caches 999G",
            "pm suspend --user 0 com.example.app",
            "settings get global preferred_network_mode",
            "wm size",
            "rm -f /data/local/tmp/temp.apk",
            "echo hello world",
        )

        for (cmd in safeCommands) {
            val decision = filter.check(cmd)
            assertTrue(decision.allowed, "安全指令不應被誤殺：$cmd (${decision.reason})")
        }
    }

    @Test
    fun commandRouterRejectsDangerousCommandWithoutSendingToDevice() = runTest {
        val dm = DeviceManager()
        var sentCount = 0
        dm.register(
            DeviceSession(
                deviceId = "dev-safe",
                deviceInfo = DeviceInfo("Pixel 9", "Google", "15", 35, "1080x2400", false, 4700),
                capabilities = listOf("shell"),
                sendText = { sentCount++ },
                lastPongMs = 1_000L,
                status = DeviceStatus.ONLINE,
            ),
        )

        val logs = mutableListOf<String>()
        val router = CommandRouter(dm, logger = { logs += it })
        val result = router.execShell("dev-safe", "'rm' \"-rf\"  /")
        assertFalse(result.ok)
        assertEquals(ErrorCodes.UNSUPPORTED, result.error?.code)
        assertEquals(0, sentCount, "危險指令絕不可送往裝置")
        assertTrue(logs.isNotEmpty())
    }

    @Test
    fun apiHostCheckOnlyAllowsLoopback() {
        assertTrue(PcServer.isAllowedApiHost("127.0.0.1", "127.0.0.1"))
        assertTrue(PcServer.isAllowedApiHost("localhost", "127.0.0.1"))
        assertTrue(PcServer.isAllowedApiHost("::1", "127.0.0.1"))
        assertTrue(PcServer.isAllowedApiHost("0:0:0:0:0:0:0:1", "127.0.0.1"))
        assertFalse(PcServer.isAllowedApiHost("192.168.1.50", "127.0.0.1"))
        assertFalse(PcServer.isAllowedApiHost("100.64.0.2", "127.0.0.1"))
        assertFalse(PcServer.isAllowedApiHost("10.0.0.5", "127.0.0.1"))
    }
}
