package pc.shared.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/**
 * 幻控 PhantomControl 通訊協議封裝（Envelope v1）。
 * 對應 docs/PROTOCOL.md §2 與 shared/src/commonMain/resources/schemas/envelope.schema.json。
 */
@Serializable
data class Envelope(
    val v: Int = PROTOCOL_VERSION,
    val type: String,
    val msgId: String,
    val replyTo: String? = null,
    val deviceId: String? = null,
    val ts: Long,
    val payload: JsonObject = buildJsonObject {},
)

/**
 * 協議格式違規例外。
 * 當收到未知訊息型別、不支援的協議版本、或 JSON 欄位格式不符時拋出。
 */
class ProtocolViolationException(
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause)
