package pc.agent

import kotlinx.coroutines.test.runTest
import pc.service.ShellResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GrayscaleControllerTest {

    @Test
    fun parsesTopResumedActivityAndWindowFocusFixtures() {
        val activityDump = """
            ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
              topResumedActivity=ActivityRecord{a1b2c3 u0 com.google.android.GoogleCamera/.CameraActivity t42}
        """.trimIndent()
        assertEquals("com.google.android.GoogleCamera", GrayscaleController.parseForegroundPackage(activityDump))

        val windowDump = """
              mCurrentFocus=Window{d4e5f6 u0 com.android.camera/com.android.camera.Camera}
        """.trimIndent()
        assertEquals("com.android.camera", GrayscaleController.parseForegroundPackage("", windowDump))
    }

    @Test
    fun snapshotsSettingsTemporarilyRestoresForWhitelistAndRestoresOriginalOnDisable() = runTest {
        val settings = mutableMapOf(
            GrayscaleController.KEY_DALTONIZER_ENABLED to "0",
            GrayscaleController.KEY_DALTONIZER_MODE to "12",
        )
        var currentActivityOut = "topResumedActivity=ActivityRecord{1 u0 com.example.reader/.MainActivity t1}"

        val controller = GrayscaleController(
            execShell = { cmd, _ ->
                when {
                    cmd.startsWith("settings get secure ") -> {
                        val key = cmd.removePrefix("settings get secure ").trim()
                        ShellResult(0, "${settings[key] ?: "null"}\n", "", false)
                    }
                    cmd.startsWith("settings put secure ") -> {
                        val parts = cmd.removePrefix("settings put secure ").trim().split(" ")
                        settings[parts[0]] = parts[1]
                        ShellResult(0, "", "", false)
                    }
                    cmd == "dumpsys activity activities" ->
                        ShellResult(0, currentActivityOut, "", false)
                    else -> ShellResult(0, "", "", false)
                }
            },
            pollIntervalMs = 60_000L,
        )

        // 1. 啟用灰階（快照原值 enabled=0, mode=12）
        assertTrue(controller.setGrayscale(true, listOf("com.google.android.GoogleCamera")))
        assertEquals("1", settings[GrayscaleController.KEY_DALTONIZER_ENABLED])
        assertEquals("0", settings[GrayscaleController.KEY_DALTONIZER_MODE])
        assertFalse(controller.isTemporarilyRestored)

        // 2. 前景切到白名單相機 -> 暫時還原彩色
        currentActivityOut = "topResumedActivity=ActivityRecord{2 u0 com.google.android.GoogleCamera/.CameraActivity t2}"
        assertEquals("com.google.android.GoogleCamera", controller.pollWhitelistOnce())
        assertTrue(controller.isTemporarilyRestored)
        assertEquals("0", settings[GrayscaleController.KEY_DALTONIZER_ENABLED])

        // 3. 離開相機回到一般 App -> 重新灰階
        currentActivityOut = "topResumedActivity=ActivityRecord{3 u0 com.example.reader/.MainActivity t1}"
        assertEquals("com.example.reader", controller.pollWhitelistOnce())
        assertFalse(controller.isTemporarilyRestored)
        assertEquals("1", settings[GrayscaleController.KEY_DALTONIZER_ENABLED])
        assertEquals("0", settings[GrayscaleController.KEY_DALTONIZER_MODE])

        // 4. 停用灰階 -> 完整還原原快照值（enabled=0, mode=12）
        assertTrue(controller.setGrayscale(false))
        assertFalse(controller.isActive)
        assertEquals("0", settings[GrayscaleController.KEY_DALTONIZER_ENABLED])
        assertEquals("12", settings[GrayscaleController.KEY_DALTONIZER_MODE])
    }
}
