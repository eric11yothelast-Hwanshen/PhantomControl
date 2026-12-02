package pc.agent

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import pc.service.ShellResult
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.NetworkSetModeResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AgentCommandExecutorTest {

    @Test
    fun networkSetModeSnapshotsRestoresAndReportsOemFallback() = runTest {
        val executed = mutableListOf<String>()
        var currentSetting = "26"
        var simulatedGen = "4g"

        val executor = AgentCommandExecutor(
            execShell = { cmd, _ ->
                executed += cmd
                when {
                    cmd == "settings get global preferred_network_mode" ->
                        ShellResult(0, "$currentSetting\n", "", false)
                    cmd.startsWith("settings put global preferred_network_mode ") -> {
                        currentSetting = cmd.substringAfterLast(' ')
                        ShellResult(0, "", "", false)
                    }
                    else -> ShellResult(0, "", "", false)
                }
            },
            detectCellularGen = { simulatedGen },
        )

        // 1. 鎖 4G 成功
        val lockRes = executor.execute(
            CmdRequest(
                msgId = "m1",
                deviceId = "d1",
                ts = 1L,
                cmd = CommandRegistry.NETWORK_SET_MODE,
                args = buildJsonObject { put("preferred", "4g") },
            ),
            "d1",
        )
        assertTrue(lockRes.ok)
        val lockData = EnvelopeCodec.json.decodeFromJsonElement<NetworkSetModeResult>(assertNotNull(lockRes.data))
        assertTrue(lockData.applied)
        assertEquals("4g", lockData.actualGen)
        assertEquals("26", lockData.snapshotValue)

        // 2. 還原 auto -> 寫回原值 26
        val restoreRes = executor.execute(
            CmdRequest(
                msgId = "m2",
                deviceId = "d1",
                ts = 2L,
                cmd = CommandRegistry.NETWORK_SET_MODE,
                args = buildJsonObject { put("preferred", "auto") },
            ),
            "d1",
        )
        assertTrue(restoreRes.ok)
        assertEquals("26", currentSetting)

        // 3. 模擬 OEM 不生效（actualGen 仍為 5g）-> applied = false
        simulatedGen = "5g"
        val fallbackRes = executor.execute(
            CmdRequest(
                msgId = "m3",
                deviceId = "d1",
                ts = 3L,
                cmd = CommandRegistry.NETWORK_SET_MODE,
                args = buildJsonObject { put("preferred", "4g") },
            ),
            "d1",
        )
        val fallbackData = EnvelopeCodec.json.decodeFromJsonElement<NetworkSetModeResult>(assertNotNull(fallbackRes.data))
        assertFalse(fallbackData.applied)
        assertEquals("5g", fallbackData.actualGen)
    }

    @Test
    fun dndAndFreezeCommandsSnapshotAndValidatePackageNames() = runTest {
        val commands = mutableListOf<String>()
        val executor = AgentCommandExecutor(
            execShell = { cmd, _ ->
                commands += cmd
                if (cmd == "settings get global zen_mode") {
                    ShellResult(0, "0\n", "", false)
                } else {
                    ShellResult(0, "", "", false)
                }
            },
        )

        assertTrue(executor.execute(CmdRequest("1", "d1", 1L, CommandRegistry.DND_ENABLE), "d1").ok)
        assertTrue(executor.execute(CmdRequest("2", "d1", 2L, CommandRegistry.DND_DISABLE), "d1").ok)
        assertTrue(
            executor.execute(
                CmdRequest("3", "d1", 3L, CommandRegistry.APP_FREEZE, buildJsonObject { put("packageName", "com.example.app") }),
                "d1",
            ).ok,
        )
        assertTrue(
            executor.execute(
                CmdRequest("4", "d1", 4L, CommandRegistry.APP_UNFREEZE, buildJsonObject { put("packageName", "com.example.app") }),
                "d1",
            ).ok,
        )

        assertTrue("cmd notification set_dnd on" in commands)
        assertTrue("cmd notification set_dnd off" in commands)
        assertTrue("pm suspend --user 0 com.example.app" in commands)
        assertTrue("pm unsuspend --user 0 com.example.app" in commands)

        // 含 shell 注入字元的套件名稱應被拒
        val badPkg = executor.execute(
            CmdRequest("5", "d1", 5L, CommandRegistry.APP_FREEZE, buildJsonObject { put("packageName", "com.a; rm -rf /") }),
            "d1",
        )
        assertFalse(badPkg.ok)
        assertEquals(ErrorCodes.PROTOCOL_VIOLATION, badPkg.error?.code)
    }

    @Test
    fun uiHierarchyDumpsXmlAndJsonViaAidlExec() = runTest {
        val sampleXml = """<?xml version="1.0" encoding="UTF-8"?><hierarchy rotation="0"><node index="0" text="Hello" /></hierarchy>"""
        val commands = mutableListOf<String>()
        val executor = AgentCommandExecutor(
            execShell = { cmd, _ ->
                commands += cmd
                when {
                    cmd.startsWith("uiautomator dump") -> ShellResult(0, "UI hierchary dumped to: /sdcard/window_dump.xml", "", false)
                    cmd.startsWith("cat /sdcard/window_dump.xml") -> ShellResult(0, sampleXml, "", false)
                    else -> ShellResult(1, "", "unexpected", false)
                }
            },
        )

        val xmlRes = executor.execute(
            CmdRequest("10", "d1", 10L, CommandRegistry.UI_HIERARCHY, buildJsonObject { put("format", "xml") }),
            "d1",
        )
        assertTrue(xmlRes.ok)
        assertEquals("xml", xmlRes.data!!["format"]!!.toString().trim('"'))
        assertTrue(xmlRes.data!!["xml"]!!.toString().contains("<hierarchy"))

        val jsonRes = executor.execute(
            CmdRequest("11", "d1", 11L, CommandRegistry.UI_HIERARCHY, buildJsonObject { put("format", "json") }),
            "d1",
        )
        assertTrue(jsonRes.ok)
        assertEquals("json", jsonRes.data!!["format"]!!.toString().trim('"'))
        assertTrue(jsonRes.data!!["json"] != null)
        assertTrue(commands.any { it.startsWith("uiautomator dump") })
        assertTrue(commands.any { it.startsWith("cat /sdcard/window_dump.xml") })
    }
}
