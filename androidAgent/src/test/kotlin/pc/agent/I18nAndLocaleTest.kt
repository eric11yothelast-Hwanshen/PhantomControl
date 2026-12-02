package pc.agent

import pc.agent.ui.DiagnosisStringMapper
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class I18nAndLocaleTest {

    @Test
    fun languageModeThreeStateResolvesExpectedLocales() {
        assertEquals("en", AgentLocaleManager.resolveLocale(AppLanguageMode.EN, Locale.TRADITIONAL_CHINESE).language)
        assertEquals("zh", AgentLocaleManager.resolveLocale(AppLanguageMode.ZH_TW, Locale.ENGLISH).language)
        assertEquals("TW", AgentLocaleManager.resolveLocale(AppLanguageMode.ZH_TW, Locale.ENGLISH).country)
        assertEquals(Locale.JAPANESE, AgentLocaleManager.resolveLocale(AppLanguageMode.SYSTEM, Locale.JAPANESE))
        assertEquals(Locale.TRADITIONAL_CHINESE, AgentLocaleManager.resolveLocale(AppLanguageMode.SYSTEM, Locale.TRADITIONAL_CHINESE))

        assertEquals(AppLanguageMode.ZH_TW, AppLanguageMode.fromCode("zh-TW"))
        assertEquals(AppLanguageMode.EN, AppLanguageMode.fromCode("en"))
        assertEquals(AppLanguageMode.SYSTEM, AppLanguageMode.fromCode("system"))
        assertEquals(AppLanguageMode.SYSTEM, AppLanguageMode.fromCode(null))
    }

    @Test
    fun everyConnectionErrorKindMapsToDistinctStringResources() {
        for (kind in ConnectionErrorKind.entries) {
            val summaryId = DiagnosisStringMapper.summaryRes(kind)
            val fixId = DiagnosisStringMapper.fixRes(kind)
            assertNotEquals(0, summaryId)
            assertNotEquals(0, fixId)
            assertNotEquals(summaryId, fixId)
        }
    }

    @Test
    fun enAndZhTwStringResourcesHaveExactKeyParityAndCanonicalTerms() {
        val enMap = parseStringsXml(File("src/main/res/values/strings.xml"))
        val zhMap = parseStringsXml(File("src/main/res/values-zh-rTW/strings.xml"))

        assertEquals(enMap.keys, zhMap.keys, "EN and zh-rTW strings.xml must have identical keys")

        val canonical = mapOf(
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
            "term_agent" to ("Agent" to "代理程式"),
            "term_server" to ("Server" to "伺服器"),
        )
        for ((key, pair) in canonical) {
            assertEquals(pair.first, enMap[key], "EN mismatch for $key")
            assertEquals(pair.second, zhMap[key], "zh-TW mismatch for $key")
        }
        assertTrue(enMap.size >= 50)
    }

    private fun parseStringsXml(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            val name = node.attributes.getNamedItem("name").nodeValue
            map[name] = node.textContent
        }
        return map
    }
}
