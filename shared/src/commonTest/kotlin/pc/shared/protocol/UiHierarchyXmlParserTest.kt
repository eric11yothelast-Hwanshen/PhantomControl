package pc.shared.protocol

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class UiHierarchyXmlParserTest {

    @Test
    fun parsesUiautomatorDumpFixtureToJsonTree() {
        val xml = """
            <?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
            <!-- uiautomator dump fixture -->
            <hierarchy rotation="0">
              <node index="0" text="" resource-id="" class="android.widget.FrameLayout" package="com.example.app" bounds="[0,0][1080,2400]">
                <node index="0" text="Hello &amp; &quot;World&quot;" resource-id="com.example.app:id/title" class="android.widget.TextView" clickable="false" bounds="[40,100][1040,180]" />
                <node index="1" text="Start" resource-id="com.example.app:id/btn_start" class="android.widget.Button" clickable="true" bounds="[40,200][400,320]" />
              </node>
            </hierarchy>
        """.trimIndent()

        val tree = UiHierarchyXmlParser.parseToJson(xml)
        assertEquals("hierarchy", tree["tag"]?.jsonPrimitive?.content)
        assertEquals("0", tree["attributes"]?.jsonObject?.get("rotation")?.jsonPrimitive?.content)

        val rootChildren = tree["children"]?.jsonArray
        assertEquals(1, rootChildren?.size)

        val frame = rootChildren!!.first().jsonObject
        assertEquals("node", frame["tag"]?.jsonPrimitive?.content)
        assertEquals("com.example.app", frame["attributes"]?.jsonObject?.get("package")?.jsonPrimitive?.content)

        val inner = frame["children"]?.jsonArray
        assertEquals(2, inner?.size)
        val title = inner!![0].jsonObject["attributes"]!!.jsonObject
        assertEquals("Hello & \"World\"", title["text"]?.jsonPrimitive?.content)
        assertEquals("com.example.app:id/title", title["resource-id"]?.jsonPrimitive?.content)

        val button = inner[1].jsonObject["attributes"]!!.jsonObject
        assertEquals("Start", button["text"]?.jsonPrimitive?.content)
        assertEquals("true", button["clickable"]?.jsonPrimitive?.content)
    }

    @Test
    fun rejectsMalformedXml() {
        assertFailsWith<IllegalArgumentException> {
            UiHierarchyXmlParser.parseToJson("not xml at all")
        }
        assertFailsWith<IllegalArgumentException> {
            UiHierarchyXmlParser.parseToJson("<hierarchy><node></hierarchy>")
        }
    }

    @Test
    fun uiHierarchyModelsRoundTripAndRegistryVersionIncremented() {
        assertTrue(CommandRegistry.isRegistered(CommandRegistry.UI_HIERARCHY))
        assertTrue(CommandRegistry.VERSION >= 8)

        val args = UiHierarchyArgs(format = "json")
        assertEquals(args, EnvelopeCodec.json.decodeFromString(EnvelopeCodec.json.encodeToString(UiHierarchyArgs.serializer(), args)))

        val res = UiHierarchyResult(format = "xml", xml = "<hierarchy/>")
        assertEquals(res, EnvelopeCodec.json.decodeFromString(EnvelopeCodec.json.encodeToString(UiHierarchyResult.serializer(), res)))
    }
}
