package pc.core

import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.VDisplayCreateArgs
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VDisplayManagerTest {

    private class FakeProcessHandle : ManagedProcessHandle {
        override var isAlive: Boolean = true
        var destroyed: Boolean = false
        private var exitCallback: ((Int) -> Unit)? = null

        override fun destroy() {
            destroyed = true
            isAlive = false
        }

        override fun onExit(callback: (Int) -> Unit) {
            exitCallback = callback
        }

        fun simulateExit(code: Int) {
            isAlive = false
            exitCallback?.invoke(code)
        }
    }

    @Test
    fun buildsScrcpyCommandWithDefaultsAndRejectsPackageInjection() {
        assertTrue(CommandRegistry.isRegistered(CommandRegistry.VDISPLAY_CREATE))
        assertTrue(CommandRegistry.isRegistered(CommandRegistry.VDISPLAY_DESTROY))
        assertTrue(CommandRegistry.VERSION >= 11)

        val okCmd = VDisplayManager.buildScrcpyCommand(
            scrcpyPath = "",
            args = VDisplayCreateArgs(packageName = "com.example.reader"),
        ).getOrThrow()

        assertEquals("scrcpy", okCmd[0])
        assertTrue("--new-display=1920x1080/320" in okCmd)
        assertTrue("--start-app=com.example.reader" in okCmd)
        assertTrue("--stay-awake" in okCmd)
        assertTrue("--video-codec=h265" in okCmd)

        // 套件名注入應被拒絕
        val injected = VDisplayManager.buildScrcpyCommand(
            scrcpyPath = "C:\\tools\\scrcpy.exe",
            args = VDisplayCreateArgs(packageName = "com.a; calc.exe"),
        )
        assertTrue(injected.isFailure)

        // 非法編碼器應被拒絕
        val badCodec = VDisplayManager.buildScrcpyCommand(
            scrcpyPath = "",
            args = VDisplayCreateArgs(packageName = "com.example.app", videoCodec = "h265;id"),
        )
        assertTrue(badCodec.isFailure)
    }

    @Test
    fun fakeProcessLifecycleHandlesCreateExitCallbackAndDestroy() {
        val spawnedCmds = mutableListOf<List<String>>()
        val handles = mutableListOf<FakeProcessHandle>()
        val manager = VDisplayManager(
            processFactory = { cmd ->
                spawnedCmds += cmd
                FakeProcessHandle().also { handles += it }
            },
            runAdbDevices = {
                Result.success(
                    """
                    List of devices attached
                    192.168.1.50:5555	device
                    emulator-5554	unauthorized
                    """.trimIndent(),
                )
            },
        )

        val adbList = manager.checkAdbDevices().getOrThrow()
        assertEquals(2, adbList.size)
        assertEquals("device", adbList[0].state)
        assertEquals("unauthorized", adbList[1].state)

        var exitedPair: Pair<String, Int>? = null
        val created = manager.create(
            scrcpyPath = "/usr/local/bin/scrcpy",
            args = VDisplayCreateArgs(packageName = "com.demo.app", adbSerial = "192.168.1.50:5555"),
            onExited = { id, code -> exitedPair = id to code },
        ).getOrThrow()

        assertEquals(VDisplayState.RUNNING, manager.sessions.value[created.displayId]?.state)
        assertTrue("-s" in spawnedCmds[0])
        assertTrue("192.168.1.50:5555" in spawnedCmds[0])

        // 模擬使用者手動關閉 scrcpy 視窗觸發結束回呼
        handles[0].simulateExit(0)
        assertEquals(created.displayId to 0, exitedPair)
        assertEquals(VDisplayState.EXITED, manager.sessions.value[created.displayId]?.state)

        // 再建一個並由 destroy() 終止
        val created2 = manager.create("", VDisplayCreateArgs(packageName = "com.demo.app2")).getOrThrow()
        assertTrue(manager.destroy(created2.displayId))
        assertTrue(handles[1].destroyed)
        assertFalse(handles[1].isAlive)
        assertEquals(VDisplayState.EXITED, manager.sessions.value[created2.displayId]?.state)
    }

    @Test
    fun serverConfigScrcpyPathBackwardCompatibleWithLegacyJson() {
        val tempFile = Files.createTempFile("pc-legacy-config", ".json")
        try {
            // 模擬 Phase 1/2 舊版 config.json（無 scrcpyPath 欄位）
            Files.writeString(
                tempFile,
                """{"port":48071,"listenHost":"0.0.0.0","apiListenHost":"127.0.0.1"}""",
            )
            val store = ServerConfigStore(tempFile)
            val loaded = store.loadOrCreate()
            assertEquals("", loaded.scrcpyPath)
            assertEquals(48071, loaded.port)

            val updated = loaded.copy(scrcpyPath = "D:\\scrcpy\\scrcpy.exe")
            store.save(updated)
            assertEquals("D:\\scrcpy\\scrcpy.exe", store.loadOrCreate().scrcpyPath)
        } finally {
            Files.deleteIfExists(tempFile)
        }
    }
}
