package pc.shared.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidDataPathGuardTest {

    @Test
    fun allowsValidAndroidDataAndObbPaths() {
        val r1 = AndroidDataPathGuard.validate("/sdcard/Android/data")
        assertTrue(r1.allowed)
        assertEquals("/sdcard/Android/data", r1.normalizedPath)

        val r2 = AndroidDataPathGuard.validate("/sdcard/Android/data/com.example.game/files/save.bin")
        assertTrue(r2.allowed)
        assertEquals("/sdcard/Android/data/com.example.game/files/save.bin", r2.normalizedPath)

        val r3 = AndroidDataPathGuard.validate("/sdcard/Android/obb/com.example.game/main.1.obb")
        assertTrue(r3.allowed)
        assertEquals("/sdcard/Android/obb/com.example.game/main.1.obb", r3.normalizedPath)
    }

    @Test
    fun rejectsTraversalSpoofingRelativeEmptyAndSymlinkEscape() {
        val rejectedPaths = listOf(
            "",
            "   ",
            "Android/data/com.example",
            "../etc/passwd",
            "/sdcard/Android/data/../..",
            "/sdcard/Android/data/com.app/../../DCIM/photo.jpg",
            "/sdcard/Android/data.evil/secret.txt",
            "/sdcard/Android/obb2/file.obb",
            "/sdcard/Download/file.apk",
            "/data/local/tmp/x",
            "/sdcard/Android/data/com.app/a;rm -rf /",
        )
        for (p in rejectedPaths) {
            assertFalse(AndroidDataPathGuard.validate(p).allowed, "預期拒絕路徑：$p")
        }

        // 符號連結 canonicalize 後越界
        val symlinkEscape = AndroidDataPathGuard.validate(
            rawPath = "/sdcard/Android/data/com.app/link_to_etc",
            canonicalPath = "/etc/hosts",
        )
        assertFalse(symlinkEscape.allowed)

        // 禁止直接刪除根目錄
        assertFalse(AndroidDataPathGuard.validate("/sdcard/Android/data", forbidRootItself = true).allowed)
        assertFalse(AndroidDataPathGuard.validate("/sdcard/Android/obb", forbidRootItself = true).allowed)
    }

    @Test
    fun filesCommandsRegistered() {
        assertTrue(CommandRegistry.isRegistered(CommandRegistry.FILES_LIST))
        assertTrue(CommandRegistry.isRegistered(CommandRegistry.FILES_GET))
        assertTrue(CommandRegistry.isRegistered(CommandRegistry.FILES_PUT))
        assertTrue(CommandRegistry.isRegistered(CommandRegistry.FILES_DELETE))
        assertTrue(CommandRegistry.VERSION >= 9)
    }
}
