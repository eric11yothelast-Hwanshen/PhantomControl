package pc.shared.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlin.reflect.KClass

/**
 * 訊息型別字串常數與對應型別集中表（唯一準據）。
 */
object MessageTypes {
    const val AGENT_HELLO = "agent.hello"
    const val SERVER_WELCOME = "server.welcome"
    const val SERVER_PING = "server.ping"
    const val AGENT_PONG = "agent.pong"
    const val TELEMETRY_FRAME = "telemetry.frame"
    const val CMD_REQUEST = "cmd.request"
    const val CMD_RESULT = "cmd.result"
    const val CMD_CHUNK = "cmd.chunk"
    const val CMD_CHUNK_END = "cmd.chunkEnd"
    const val EVENT_LOGCAT = "event.logcat"
    const val EVENT_CLIPBOARD_CHANGED = "event.clipboardChanged"
    const val EVENT_KEY_EVENT = "event.keyEvent"
    const val EVENT_KEY_PRESSED = "event.keyPressed"
    const val ERROR = "error"

    /** type 字串與 PcMessage 子類別雙向對照表 */
    val TYPE_TO_CLASS: Map<String, KClass<out PcMessage>> = mapOf(
        AGENT_HELLO to AgentHello::class,
        SERVER_WELCOME to ServerWelcome::class,
        SERVER_PING to ServerPing::class,
        AGENT_PONG to AgentPong::class,
        TELEMETRY_FRAME to TelemetryFrame::class,
        CMD_REQUEST to CmdRequest::class,
        CMD_RESULT to CmdResult::class,
        CMD_CHUNK to CmdChunk::class,
        CMD_CHUNK_END to CmdChunkEnd::class,
        EVENT_LOGCAT to EventLogcat::class,
        EVENT_CLIPBOARD_CHANGED to EventClipboardChanged::class,
        EVENT_KEY_EVENT to EventKeyEvent::class,
        EVENT_KEY_PRESSED to EventKeyPressed::class,
        ERROR to PcError::class,
    )

    val CLASS_TO_TYPE: Map<KClass<out PcMessage>, String> =
        TYPE_TO_CLASS.entries.associate { (type, clazz) -> clazz to type }
}

/**
 * 裝置基本硬體與系統資訊（隨 agent.hello 上報）。
 */
@Serializable
data class DeviceInfo(
    val model: String,
    val brand: String,
    val androidVersion: String,
    val sdkInt: Int,
    val screenSize: String,
    val isTablet: Boolean,
    val batteryCapacityMah: Int,
)

/**
 * 單顆 CPU 核心遙測資料。
 */
@Serializable
data class CpuCoreTelemetry(
    val core: Int,
    val freqKHz: Int,
    val minFreqKHz: Int? = null,
    val maxFreqKHz: Int? = null,
    val loadPct: Double? = null,
)

/**
 * GPU 遙測資料（部分 SoC 不可讀時欄位為 null）。
 */
@Serializable
data class GpuTelemetry(
    val freqKHz: Int? = null,
    val loadPct: Double? = null,
)

/**
 * 電池遙測資料（currentMa 正=放電，負=充電）。
 */
@Serializable
data class BatteryTelemetry(
    val tempDeciC: Int? = null,
    val currentMa: Int? = null,
    val voltageMv: Int? = null,
    val levelPct: Int? = null,
    val charging: Boolean? = null,
)

/**
 * 記憶體遙測資料（單位 MB）。
 */
@Serializable
data class MemoryTelemetry(
    val totalMb: Int? = null,
    val usedMb: Int? = null,
    val availableMb: Int? = null,
)

/**
 * 網路狀態遙測資料。
 */
@Serializable
data class NetworkTelemetry(
    val type: String? = null,
    val cellularGen: String? = null,
    val rxKbps: Double? = null,
    val txKbps: Double? = null,
    val latencyMs: Int? = null,
)

/**
 * 命令執行錯誤明細。
 */
@Serializable
data class CmdErrorDetail(
    val code: String,
    val message: String,
)

/**
 * 幻控 PhantomControl 所有 WebSocket 訊息的共同封閉介面。
 */
sealed interface PcMessage {
    val v: Int
    val type: String
    val msgId: String
    val replyTo: String?
    val deviceId: String?
    val ts: Long
}

/**
 * Agent 連線後送出的第一幀，攜帶裝置資訊、能力清單與驗證 Token。
 */
data class AgentHello(
    override val msgId: String,
    override val deviceId: String,
    override val ts: Long,
    val authToken: String,
    val deviceInfo: DeviceInfo,
    val capabilities: List<String>,
    override val replyTo: String? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.AGENT_HELLO
}

/**
 * Server 驗證完成後回傳的歡迎訊息。
 */
data class ServerWelcome(
    override val msgId: String,
    override val replyTo: String? = null,
    override val deviceId: String? = null,
    override val ts: Long,
    val ok: Boolean,
    val serverVersion: String? = null,
    val heartbeatMs: Int = 5_000,
    val commandRegistryVersion: Int? = null,
    val telemetryIntervalMs: Int? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.SERVER_WELCOME
}

/**
 * Server 週期性發送的心跳探測訊息。
 */
data class ServerPing(
    override val msgId: String,
    override val ts: Long,
    override val deviceId: String? = null,
    override val replyTo: String? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.SERVER_PING
}

/**
 * Agent 回應 ServerPing 的心跳確認訊息。
 */
data class AgentPong(
    override val msgId: String,
    override val replyTo: String? = null,
    override val deviceId: String,
    override val ts: Long,
    val loadPct: Double? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.AGENT_PONG
}

/**
 * Agent 定時回報的硬體遙測幀。
 */
data class TelemetryFrame(
    override val msgId: String,
    override val deviceId: String,
    override val ts: Long,
    val cpu: List<CpuCoreTelemetry>,
    val gpu: GpuTelemetry? = null,
    val battery: BatteryTelemetry,
    val mem: MemoryTelemetry,
    val net: NetworkTelemetry,
    override val replyTo: String? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.TELEMETRY_FRAME
}

/**
 * Server 派發給 Agent 的命令請求。
 */
data class CmdRequest(
    override val msgId: String,
    override val deviceId: String? = null,
    override val ts: Long,
    val cmd: String,
    val args: JsonObject = buildJsonObject {},
    val timeoutMs: Int = CommandRegistry.DEFAULT_TIMEOUT_MS,
    override val replyTo: String? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.CMD_REQUEST
}

/**
 * Agent 回傳給 Server 的命令執行結果（以 replyTo 綁定對應 CmdRequest.msgId）。
 */
data class CmdResult(
    override val msgId: String,
    override val replyTo: String,
    override val deviceId: String? = null,
    override val ts: Long,
    val cmd: String,
    val ok: Boolean,
    val exitCode: Int? = null,
    val stdout: String? = null,
    val stderr: String? = null,
    val data: JsonObject? = null,
    val error: CmdErrorDetail? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.CMD_RESULT
}

/**
 * 大酬載分塊傳輸幀。
 */
data class CmdChunk(
    override val msgId: String,
    override val deviceId: String? = null,
    override val ts: Long,
    val streamId: String,
    val seq: Int,
    val b64: String,
    val totalBytes: Long? = null,
    override val replyTo: String? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.CMD_CHUNK
}

/**
 * 分塊傳輸結尾幀，攜帶整體 SHA-256 校驗碼。
 */
data class CmdChunkEnd(
    override val msgId: String,
    override val deviceId: String? = null,
    override val ts: Long,
    val streamId: String,
    val seq: Int,
    val b64: String = "",
    val totalBytes: Long? = null,
    val checksum: String,
    override val replyTo: String? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.CMD_CHUNK_END
}

/**
 * 裝置主動推送的 Logcat 日誌事件。
 */
data class EventLogcat(
    override val msgId: String,
    override val deviceId: String,
    override val ts: Long,
    val subscriptionId: String,
    val level: String,
    val tag: String,
    val line: String,
    override val replyTo: String? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.EVENT_LOGCAT
}

/**
 * 裝置主動推送的系統剪貼簿變更事件。
 */
data class EventClipboardChanged(
    override val msgId: String,
    override val deviceId: String,
    override val ts: Long,
    val text: String,
    val deviceTs: Long,
    override val replyTo: String? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.EVENT_CLIPBOARD_CHANGED
}

/**
 * 裝置主動推送的實體按鍵／藍牙媒體鍵事件。
 */
data class EventKeyEvent(
    override val msgId: String,
    override val deviceId: String,
    override val ts: Long,
    val source: String,
    val combo: String,
    val eventTs: Long,
    override val replyTo: String? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.EVENT_KEY_EVENT
}

/**
 * 裝置主動推送的按鍵／組合鍵事件（P3-03 KeyMapper）。
 */
data class EventKeyPressed(
    override val msgId: String,
    override val deviceId: String,
    override val ts: Long,
    val keyCode: String,
    val comboId: String? = null,
    val deviceTs: Long,
    override val replyTo: String? = null,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.EVENT_KEY_PRESSED
}

/**
 * 協議或驗證層級的錯誤幀。
 */
data class PcError(
    override val msgId: String,
    override val replyTo: String? = null,
    override val deviceId: String? = null,
    override val ts: Long,
    val code: String,
    val message: String,
    override val v: Int = PROTOCOL_VERSION,
) : PcMessage {
    override val type: String = MessageTypes.ERROR
}
