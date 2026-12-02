package pc.shared.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 輕量級純 Kotlin XML 解析器（零外部依賴、commonMain 可編譯）：
 * 專門將 `uiautomator dump` 產生的 XML 節點樹轉換為結構化 JSON 物件樹。
 */
object UiHierarchyXmlParser {

    /**
     * 將 `uiautomator dump` XML 字串解析為 [JsonObject]。
     * 每個節點結構為 `{ "tag": "...", "attributes": { ... }, "children": [ ... ] }`。
     */
    fun parseToJson(xml: String): JsonObject {
        val parser = CursorParser(xml)
        return parser.parseDocument()
    }

    private class CursorParser(private val input: String) {
        private var pos: Int = 0
        private val len: Int = input.length

        fun parseDocument(): JsonObject {
            skipIgnorable()
            if (pos >= len || input[pos] != '<') {
                throw IllegalArgumentException("無效的 UI 階層 XML：找不到根元素")
            }
            return parseElement()
        }

        private fun skipIgnorable() {
            while (pos < len) {
                skipWhitespace()
                when {
                    startsWith("<?") -> {
                        val end = input.indexOf("?>", pos + 2)
                        if (end < 0) throw IllegalArgumentException("未閉合的 XML 宣告")
                        pos = end + 2
                    }
                    startsWith("<!--") -> {
                        val end = input.indexOf("-->", pos + 4)
                        if (end < 0) throw IllegalArgumentException("未閉合的 XML 註解")
                        pos = end + 3
                    }
                    else -> return
                }
            }
        }

        private fun parseElement(): JsonObject {
            expect('<')
            val tagName = readName()
            if (tagName.isEmpty()) {
                throw IllegalArgumentException("位置 $pos 處缺少標籤名稱")
            }

            val attributes = LinkedHashMap<String, String>()
            while (pos < len) {
                skipWhitespace()
                if (startsWith("/>")) {
                    pos += 2
                    return buildNode(tagName, attributes, emptyList())
                }
                if (pos < len && input[pos] == '>') {
                    pos++
                    break
                }
                val attrName = readName()
                if (attrName.isEmpty()) {
                    throw IllegalArgumentException("位置 $pos 處屬性名稱無效")
                }
                skipWhitespace()
                expect('=')
                skipWhitespace()
                val attrValue = readQuotedValue()
                attributes[attrName] = unescapeXml(attrValue)
            }

            val children = mutableListOf<JsonObject>()
            while (pos < len) {
                skipIgnorable()
                if (startsWith("</")) {
                    pos += 2
                    val closeTag = readName()
                    skipWhitespace()
                    expect('>')
                    if (closeTag != tagName) {
                        throw IllegalArgumentException("標籤不匹配：<$tagName> 與 </$closeTag>")
                    }
                    return buildNode(tagName, attributes, children)
                }
                if (pos < len && input[pos] == '<') {
                    children.add(parseElement())
                } else {
                    // 略過節點間純文字內容（uiautomator dump 屬性皆放於 attributes）
                    while (pos < len && input[pos] != '<') {
                        pos++
                    }
                }
            }
            throw IllegalArgumentException("未閉合的元素：<$tagName>")
        }

        private fun buildNode(
            tag: String,
            attributes: Map<String, String>,
            children: List<JsonObject>,
        ): JsonObject = buildJsonObject {
            put("tag", tag)
            put(
                "attributes",
                buildJsonObject {
                    for ((k, v) in attributes) {
                        put(k, JsonPrimitive(v))
                    }
                },
            )
            put(
                "children",
                buildJsonArray {
                    for (child in children) {
                        add(child)
                    }
                },
            )
        }

        private fun readName(): String {
            val start = pos
            while (pos < len) {
                val c = input[pos]
                if (c.isLetterOrDigit() || c == '_' || c == '-' || c == ':' || c == '.') {
                    pos++
                } else {
                    break
                }
            }
            return input.substring(start, pos)
        }

        private fun readQuotedValue(): String {
            if (pos >= len) throw IllegalArgumentException("位置 $pos 處預期引號但到達結尾")
            val quote = input[pos]
            if (quote != '"' && quote != '\'') {
                throw IllegalArgumentException("位置 $pos 處預期引號，實際為 '$quote'")
            }
            pos++
            val start = pos
            while (pos < len && input[pos] != quote) {
                pos++
            }
            if (pos >= len) throw IllegalArgumentException("未閉合的屬性引號")
            val value = input.substring(start, pos)
            pos++
            return value
        }

        private fun skipWhitespace() {
            while (pos < len && input[pos].isWhitespace()) {
                pos++
            }
        }

        private fun startsWith(prefix: String): Boolean =
            input.regionMatches(pos, prefix, 0, prefix.length)

        private fun expect(ch: Char) {
            if (pos >= len || input[pos] != ch) {
                val actual = if (pos < len) "'${input[pos]}'" else "EOF"
                throw IllegalArgumentException("位置 $pos 處預期 '$ch'，實際為 $actual")
            }
            pos++
        }

        private fun unescapeXml(raw: String): String {
            if ('&' !in raw) return raw
            return raw
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&")
        }
    }
}
