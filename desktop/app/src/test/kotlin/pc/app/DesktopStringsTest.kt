package pc.app

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopStringsTest {

    @Test
    fun languageThreeStateResolvesWithSystemLocale() {
        assertTrue(DesktopStrings.resolveIsZhTw(AppLanguage.ZH_TW, Locale.ENGLISH))
        assertFalse(DesktopStrings.resolveIsZhTw(AppLanguage.EN, Locale.TRADITIONAL_CHINESE))
        assertTrue(DesktopStrings.resolveIsZhTw(AppLanguage.SYSTEM, Locale.TRADITIONAL_CHINESE))
        assertFalse(DesktopStrings.resolveIsZhTw(AppLanguage.SYSTEM, Locale.ENGLISH))
        assertFalse(DesktopStrings.resolveIsZhTw(AppLanguage.SYSTEM, Locale.JAPANESE))
    }

    @Test
    fun enAndZhTwMapsHaveExactKeyParityAndCanonical20Terms() {
        assertEquals(DesktopStrings.enMap.keys, DesktopStrings.zhTwMap.keys)

        val canonical20 = mapOf(
            "nav_dashboard" to ("Dashboard" to "儀表板"),
            "nav_scenes" to ("Scenes" to "場景"),
            "nav_processes" to ("Processes" to "處理程序"),
            "nav_maintenance" to ("Maintenance" to "維護"),
            "nav_clipboard" to ("Clipboard" to "剪貼簿"),
            "nav_focus" to ("Focus" to "專注"),
            "nav_files" to ("Files" to "檔案"),
            "nav_key_mapper" to ("Key Mapper" to "按鍵映射"),
            "nav_virtual_display" to ("Virtual Display" to "虛擬副屏"),
            "nav_wakelock" to ("Wakelock" to "喚醒鎖"),
            "nav_logcat" to ("Logcat" to "Logcat"),
            "nav_settings" to ("Settings" to "設定"),
            "nav_about" to ("About" to "關於"),
            "term_agent" to ("Agent" to "代理程式"),
            "term_server" to ("Server" to "伺服器"),
            "term_connect" to ("Connect" to "連線"),
            "term_disconnect" to ("Disconnect" to "中斷連線"),
            "term_connected" to ("Connected" to "已連線"),
            "term_disconnected" to ("Disconnected" to "未連線"),
            "term_language" to ("Language" to "語言"),
        )
        assertEquals(20, canonical20.size)
        for ((key, expected) in canonical20) {
            assertEquals(expected.first, DesktopStrings.get(key, language = AppLanguage.EN), "EN mismatch: $key")
            assertEquals(expected.second, DesktopStrings.get(key, language = AppLanguage.ZH_TW), "zh-TW mismatch: $key")
        }
    }

    @Test
    fun dynamicFormatArgumentsWorkInBothLanguages() {
        assertEquals(
            "2 device(s) connected",
            DesktopStrings.get("topbar_devices_connected", 2, language = AppLanguage.EN),
        )
        assertEquals(
            "已連線 2 台裝置",
            DesktopStrings.get("topbar_devices_connected", 2, language = AppLanguage.ZH_TW),
        )
    }
}
