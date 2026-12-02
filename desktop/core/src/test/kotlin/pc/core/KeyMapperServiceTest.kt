package pc.core

import kotlinx.coroutines.test.runTest
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.EventKeyPressed
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeyMapperServiceTest {

    @Test
    fun powerShellWhitelistAllowsOnlyActionsDirAliases() {
        val tempRoot = File(System.getProperty("java.io.tmpdir"), "pc-actions-test-${System.nanoTime()}").apply { mkdirs() }
        val actionsDir = File(tempRoot, "actions").apply { mkdirs() }
        val outsideScript = File(tempRoot, "outside.ps1").apply { writeText("Write-Host bad") }
        val allowedScript = File(actionsDir, "mute_mic.ps1").apply { writeText("Write-Host ok") }

        try {
            val whitelist = PowerShellActionWhitelist(actionsDir)
            assertEquals(listOf("mute_mic"), whitelist.listAliases())
            val cmd = whitelist.buildCommand("mute_mic")
            assertNotNull(cmd)
            assertEquals("powershell.exe", cmd[0])
            assertEquals(allowedScript.canonicalPath, cmd.last())

            // 拒絕目錄外路徑、相對穿越、絕對路徑、命令注入
            assertNull(whitelist.buildCommand("../outside"))
            assertNull(whitelist.buildCommand(outsideScript.absolutePath))
            assertNull(whitelist.buildCommand("C:\\Windows\\System32\\calc.exe"))
            assertNull(whitelist.buildCommand("/tmp/evil.ps1"))
            assertNull(whitelist.buildCommand("mute_mic; rm -rf /"))
            assertNull(whitelist.buildCommand("nonexistent"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun keyMapperServicePersistsBindingsDispatchesEventsAndBlocksPowerKey() = runTest {
        val tempRoot = File(System.getProperty("java.io.tmpdir"), "pc-km-test-${System.nanoTime()}").apply { mkdirs() }
        val configFile = File(tempRoot, "keymapper.json")
        val actionsDir = File(tempRoot, "actions").apply { mkdirs() }
        File(actionsDir, "toggle_lights.ps1").writeText("Write-Host lights")

        try {
            val dm = DeviceManager()
            val router = CommandRouter(dm)
            val ranCommands = mutableListOf<List<String>>()
            val sentMedia = mutableListOf<String>()

            val store = KeyMapperConfigStore(configFile)
            val service = KeyMapperService(
                commandRouter = router,
                configStore = store,
                actionWhitelist = PowerShellActionWhitelist(actionsDir),
                runLocalCommand = { cmd -> ranCommands += cmd; true },
                sendPcMediaKey = { m -> sentMedia += m; true },
                logger = {},
            )

            service.addBinding(
                KeyBinding(
                    id = "b-ps1",
                    direction = KeyBindingDirection.PHONE_TO_PC,
                    trigger = "KEYCODE_MEDIA_PLAY_PAUSE:LONG_PRESS",
                    actionType = KeyActionType.PS1_ALIAS,
                    actionValue = "toggle_lights",
                ),
            )

            // 驗證持久化存取
            val reloaded = store.loadOrCreate()
            assertTrue(reloaded.bindings.any { it.id == "b-ps1" })

            // 藍牙鍵長按觸發白名單 .ps1
            val okPs1 = service.onDeviceKeyPressed(
                EventKeyPressed("m1", "d1", 1L, "KEYCODE_MEDIA_PLAY_PAUSE", "LONG_PRESS", 1L),
            )
            assertTrue(okPs1)
            assertEquals(1, ranCommands.size)
            assertTrue(ranCommands[0].last().endsWith("toggle_lights.ps1"))

            // 預設雙擊觸發 Windows 媒體下一首
            val okMedia = service.onDeviceKeyPressed(
                EventKeyPressed("m2", "d1", 2L, "KEYCODE_MEDIA_PLAY_PAUSE", "DOUBLE_CLICK", 2L),
            )
            assertTrue(okMedia)
            assertEquals(listOf("MEDIA_NEXT"), sentMedia)

            // 預設音量組合觸發固定休眠指令
            val okSleep = service.onDeviceKeyPressed(
                EventKeyPressed("m3", "d1", 3L, "VOLUME_COMBO", "VOLUME_UP_DOWN", 3L),
            )
            assertTrue(okSleep)
            assertEquals(PowerShellActionWhitelist.SLEEP_COMMAND, ranCommands.last())

            // Windows → 手機：拒絕 KEYCODE_POWER
            val powerRes = service.triggerPhoneKey("d1", "KEYCODE_POWER")
            assertFalse(powerRes.ok)
            assertEquals(ErrorCodes.UNSUPPORTED, powerRes.error?.code)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
