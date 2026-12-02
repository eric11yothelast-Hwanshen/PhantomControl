package pc.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * 掃描桌面端配對 QR 後解析出的連線資料。
 */
data class PairingQrData(
    val version: Int,
    val name: String,
    val ip: String,
    val port: Int,
    val token: String,
)

/**
 * QR 配對內容防呆解析結果。
 */
sealed interface PairingQrParseResult {
    data class Valid(val data: PairingQrData) : PairingQrParseResult
    data class VersionMismatch(val foundVersion: Int, val expectedVersion: Int) : PairingQrParseResult
    data class Invalid(val reason: String) : PairingQrParseResult
}

/**
 * 幻控配對 QR 解析器：
 * 期望 JSON：`{"v":1,"name":"<電腦名稱>","ip":"<IPv4>","port":48071,"token":"<64hex>"}`。
 * QR 屬於外部未信任輸入，任何格式錯誤、缺欄、型別錯誤或非法值均安全回傳 [PairingQrParseResult.Invalid]。
 */
object PairingQrCodec {
    const val SUPPORTED_VERSION: Int = 1
    private const val MAX_PAYLOAD_LENGTH: Int = 2048
    private const val MAX_NAME_LENGTH: Int = 64

    private val ipv4Pattern = Regex(
        "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$",
    )
    private val hex64Pattern = Regex("^[0-9a-fA-F]{64}$")

    fun parse(raw: String?): PairingQrParseResult {
        val trimmed = raw
            ?.replace("\uFEFF", "")
            ?.replace("\u200B", "")
            ?.replace("\u200C", "")
            ?.replace("\u200D", "")
            ?.trim()
            .orEmpty()
        if (trimmed.isEmpty() || trimmed.length > MAX_PAYLOAD_LENGTH || !trimmed.startsWith("{")) {
            return PairingQrParseResult.Invalid("not_json_object")
        }

        val jsonObject = runCatching {
            Json.parseToJsonElement(trimmed) as? JsonObject
        }.getOrNull() ?: return PairingQrParseResult.Invalid("malformed_json")

        val version = jsonObject.readStrictInt("v")
            ?: return PairingQrParseResult.Invalid("missing_or_invalid_v")
        if (version != SUPPORTED_VERSION) {
            return PairingQrParseResult.VersionMismatch(
                foundVersion = version,
                expectedVersion = SUPPORTED_VERSION,
            )
        }

        val name = jsonObject.readStrictString("name")?.trim()?.take(MAX_NAME_LENGTH).orEmpty()
        if (name.isEmpty()) {
            return PairingQrParseResult.Invalid("missing_name")
        }

        val ip = jsonObject.readStrictString("ip")?.trim().orEmpty()
        if (!ipv4Pattern.matches(ip)) {
            return PairingQrParseResult.Invalid("invalid_ip")
        }

        val port = jsonObject.readStrictInt("port")
            ?: return PairingQrParseResult.Invalid("missing_or_invalid_port")
        if (port !in 1..65535) {
            return PairingQrParseResult.Invalid("port_out_of_range")
        }

        val token = jsonObject.readStrictString("token")?.trim().orEmpty()
        if (!hex64Pattern.matches(token)) {
            return PairingQrParseResult.Invalid("invalid_token")
        }

        return PairingQrParseResult.Valid(
            PairingQrData(
                version = version,
                name = name,
                ip = ip,
                port = port,
                token = token,
            ),
        )
    }

    private fun JsonObject.readStrictInt(key: String): Int? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.intOrNull
    }

    private fun JsonObject.readStrictString(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.content
    }
}
