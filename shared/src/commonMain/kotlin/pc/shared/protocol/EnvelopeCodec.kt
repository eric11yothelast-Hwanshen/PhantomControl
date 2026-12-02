package pc.shared.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/**
 * Envelope 編解碼器：負責 PcMessage 與 JSON 字串之間的雙向轉換。
 * 訊息型別與類別的映射統一由 [MessageTypes] 管理。
 */
object EnvelopeCodec {
    val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = false
        explicitNulls = false
    }

    /**
     * 將 [PcMessage] 編碼為符合 Envelope v1 格式的 JSON 字串。
     */
    fun encode(msg: PcMessage): String {
        val type = MessageTypes.CLASS_TO_TYPE[msg::class]
            ?: throw ProtocolViolationException("未註冊的訊息類別：${msg::class}")

        val payload: JsonObject = when (msg) {
            is AgentHello -> json.encodeToJsonElement(
                AgentHelloPayload(
                    deviceId = msg.deviceId,
                    authToken = msg.authToken,
                    deviceInfo = msg.deviceInfo,
                    capabilities = msg.capabilities,
                ),
            ).jsonObject

            is ServerWelcome -> json.encodeToJsonElement(
                ServerWelcomePayload(
                    ok = msg.ok,
                    serverVersion = msg.serverVersion,
                    heartbeatMs = msg.heartbeatMs,
                    commandRegistryVersion = msg.commandRegistryVersion,
                    telemetryIntervalMs = msg.telemetryIntervalMs,
                ),
            ).jsonObject

            is ServerPing -> buildJsonObject {}

            is AgentPong -> json.encodeToJsonElement(
                AgentPongPayload(loadPct = msg.loadPct),
            ).jsonObject

            is TelemetryFrame -> json.encodeToJsonElement(
                TelemetryFramePayload(
                    cpu = msg.cpu,
                    gpu = msg.gpu,
                    battery = msg.battery,
                    mem = msg.mem,
                    net = msg.net,
                ),
            ).jsonObject

            is CmdRequest -> json.encodeToJsonElement(
                CmdRequestPayload(
                    cmd = msg.cmd,
                    args = msg.args,
                    timeoutMs = msg.timeoutMs,
                ),
            ).jsonObject

            is CmdResult -> json.encodeToJsonElement(
                CmdResultPayload(
                    cmd = msg.cmd,
                    ok = msg.ok,
                    exitCode = msg.exitCode,
                    stdout = msg.stdout,
                    stderr = msg.stderr,
                    data = msg.data,
                    error = msg.error,
                ),
            ).jsonObject

            is CmdChunk -> json.encodeToJsonElement(
                CmdChunkPayload(
                    streamId = msg.streamId,
                    seq = msg.seq,
                    b64 = msg.b64,
                    totalBytes = msg.totalBytes,
                ),
            ).jsonObject

            is CmdChunkEnd -> json.encodeToJsonElement(
                CmdChunkEndPayload(
                    streamId = msg.streamId,
                    seq = msg.seq,
                    b64 = msg.b64,
                    totalBytes = msg.totalBytes,
                    checksum = msg.checksum,
                ),
            ).jsonObject

            is EventLogcat -> json.encodeToJsonElement(
                EventLogcatPayload(
                    subscriptionId = msg.subscriptionId,
                    level = msg.level,
                    tag = msg.tag,
                    line = msg.line,
                ),
            ).jsonObject

            is EventClipboardChanged -> json.encodeToJsonElement(
                EventClipboardChangedPayload(
                    text = msg.text,
                    deviceTs = msg.deviceTs,
                ),
            ).jsonObject

            is EventKeyEvent -> json.encodeToJsonElement(
                EventKeyEventPayload(
                    source = msg.source,
                    combo = msg.combo,
                    ts = msg.eventTs,
                ),
            ).jsonObject

            is EventKeyPressed -> json.encodeToJsonElement(
                EventKeyPressedPayload(
                    keyCode = msg.keyCode,
                    comboId = msg.comboId,
                    deviceTs = msg.deviceTs,
                ),
            ).jsonObject

            is PcError -> json.encodeToJsonElement(
                PcErrorPayload(
                    code = msg.code,
                    message = msg.message,
                ),
            ).jsonObject
        }

        val envelope = Envelope(
            v = msg.v,
            type = type,
            msgId = msg.msgId,
            replyTo = msg.replyTo,
            deviceId = msg.deviceId,
            ts = msg.ts,
            payload = payload,
        )
        return json.encodeToString(Envelope.serializer(), envelope)
    }

    /**
     * 將 JSON 字串解碼為對應的 [PcMessage] 子型別。
     * 若 JSON 語法錯誤、版本不符或 type 無法識別，拋出 [ProtocolViolationException]。
     */
    fun decode(raw: String): PcMessage {
        val envelope = try {
            json.decodeFromString(Envelope.serializer(), raw)
        } catch (e: SerializationException) {
            throw ProtocolViolationException("無效的 Envelope JSON 格式：${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw ProtocolViolationException("無效的 Envelope 內容：${e.message}", e)
        }

        if (envelope.v != PROTOCOL_VERSION) {
            throw ProtocolViolationException("不支援的協議版本：${envelope.v}")
        }

        if (envelope.type !in MessageTypes.TYPE_TO_CLASS) {
            throw ProtocolViolationException("未知的訊息型別：${envelope.type}")
        }

        return try {
            when (envelope.type) {
                MessageTypes.AGENT_HELLO -> {
                    val p = json.decodeFromJsonElement<AgentHelloPayload>(envelope.payload)
                    AgentHello(
                        msgId = envelope.msgId,
                        deviceId = envelope.deviceId ?: p.deviceId,
                        ts = envelope.ts,
                        authToken = p.authToken,
                        deviceInfo = p.deviceInfo,
                        capabilities = p.capabilities,
                        replyTo = envelope.replyTo,
                        v = envelope.v,
                    )
                }

                MessageTypes.SERVER_WELCOME -> {
                    val p = json.decodeFromJsonElement<ServerWelcomePayload>(envelope.payload)
                    ServerWelcome(
                        msgId = envelope.msgId,
                        replyTo = envelope.replyTo,
                        deviceId = envelope.deviceId,
                        ts = envelope.ts,
                        ok = p.ok,
                        serverVersion = p.serverVersion,
                        heartbeatMs = p.heartbeatMs,
                        commandRegistryVersion = p.commandRegistryVersion,
                        telemetryIntervalMs = p.telemetryIntervalMs,
                        v = envelope.v,
                    )
                }

                MessageTypes.SERVER_PING -> ServerPing(
                    msgId = envelope.msgId,
                    ts = envelope.ts,
                    deviceId = envelope.deviceId,
                    replyTo = envelope.replyTo,
                    v = envelope.v,
                )

                MessageTypes.AGENT_PONG -> {
                    val p = json.decodeFromJsonElement<AgentPongPayload>(envelope.payload)
                    val deviceId = envelope.deviceId
                        ?: throw ProtocolViolationException("agent.pong 缺少必要欄位 deviceId")
                    AgentPong(
                        msgId = envelope.msgId,
                        replyTo = envelope.replyTo,
                        deviceId = deviceId,
                        ts = envelope.ts,
                        loadPct = p.loadPct,
                        v = envelope.v,
                    )
                }

                MessageTypes.TELEMETRY_FRAME -> {
                    val p = json.decodeFromJsonElement<TelemetryFramePayload>(envelope.payload)
                    val deviceId = envelope.deviceId
                        ?: throw ProtocolViolationException("telemetry.frame 缺少必要欄位 deviceId")
                    TelemetryFrame(
                        msgId = envelope.msgId,
                        deviceId = deviceId,
                        ts = envelope.ts,
                        cpu = p.cpu,
                        gpu = p.gpu,
                        battery = p.battery,
                        mem = p.mem,
                        net = p.net,
                        replyTo = envelope.replyTo,
                        v = envelope.v,
                    )
                }

                MessageTypes.CMD_REQUEST -> {
                    val p = json.decodeFromJsonElement<CmdRequestPayload>(envelope.payload)
                    CmdRequest(
                        msgId = envelope.msgId,
                        deviceId = envelope.deviceId,
                        ts = envelope.ts,
                        cmd = p.cmd,
                        args = p.args,
                        timeoutMs = p.timeoutMs,
                        replyTo = envelope.replyTo,
                        v = envelope.v,
                    )
                }

                MessageTypes.CMD_RESULT -> {
                    val p = json.decodeFromJsonElement<CmdResultPayload>(envelope.payload)
                    val replyTo = envelope.replyTo
                        ?: throw ProtocolViolationException("cmd.result 缺少必要欄位 replyTo")
                    CmdResult(
                        msgId = envelope.msgId,
                        replyTo = replyTo,
                        deviceId = envelope.deviceId,
                        ts = envelope.ts,
                        cmd = p.cmd,
                        ok = p.ok,
                        exitCode = p.exitCode,
                        stdout = p.stdout,
                        stderr = p.stderr,
                        data = p.data,
                        error = p.error,
                        v = envelope.v,
                    )
                }

                MessageTypes.CMD_CHUNK -> {
                    val p = json.decodeFromJsonElement<CmdChunkPayload>(envelope.payload)
                    CmdChunk(
                        msgId = envelope.msgId,
                        deviceId = envelope.deviceId,
                        ts = envelope.ts,
                        streamId = p.streamId,
                        seq = p.seq,
                        b64 = p.b64,
                        totalBytes = p.totalBytes,
                        replyTo = envelope.replyTo,
                        v = envelope.v,
                    )
                }

                MessageTypes.CMD_CHUNK_END -> {
                    val p = json.decodeFromJsonElement<CmdChunkEndPayload>(envelope.payload)
                    CmdChunkEnd(
                        msgId = envelope.msgId,
                        deviceId = envelope.deviceId,
                        ts = envelope.ts,
                        streamId = p.streamId,
                        seq = p.seq,
                        b64 = p.b64,
                        totalBytes = p.totalBytes,
                        checksum = p.checksum,
                        replyTo = envelope.replyTo,
                        v = envelope.v,
                    )
                }

                MessageTypes.EVENT_LOGCAT -> {
                    val p = json.decodeFromJsonElement<EventLogcatPayload>(envelope.payload)
                    val deviceId = envelope.deviceId
                        ?: throw ProtocolViolationException("event.logcat 缺少必要欄位 deviceId")
                    EventLogcat(
                        msgId = envelope.msgId,
                        deviceId = deviceId,
                        ts = envelope.ts,
                        subscriptionId = p.subscriptionId,
                        level = p.level,
                        tag = p.tag,
                        line = p.line,
                        replyTo = envelope.replyTo,
                        v = envelope.v,
                    )
                }

                MessageTypes.EVENT_CLIPBOARD_CHANGED -> {
                    val p = json.decodeFromJsonElement<EventClipboardChangedPayload>(envelope.payload)
                    val deviceId = envelope.deviceId
                        ?: throw ProtocolViolationException("event.clipboardChanged 缺少必要欄位 deviceId")
                    EventClipboardChanged(
                        msgId = envelope.msgId,
                        deviceId = deviceId,
                        ts = envelope.ts,
                        text = p.text,
                        deviceTs = p.deviceTs,
                        replyTo = envelope.replyTo,
                        v = envelope.v,
                    )
                }

                MessageTypes.EVENT_KEY_EVENT -> {
                    val p = json.decodeFromJsonElement<EventKeyEventPayload>(envelope.payload)
                    val deviceId = envelope.deviceId
                        ?: throw ProtocolViolationException("event.keyEvent 缺少必要欄位 deviceId")
                    EventKeyEvent(
                        msgId = envelope.msgId,
                        deviceId = deviceId,
                        ts = envelope.ts,
                        source = p.source,
                        combo = p.combo,
                        eventTs = p.ts,
                        replyTo = envelope.replyTo,
                        v = envelope.v,
                    )
                }

                MessageTypes.EVENT_KEY_PRESSED -> {
                    val p = json.decodeFromJsonElement<EventKeyPressedPayload>(envelope.payload)
                    val deviceId = envelope.deviceId
                        ?: throw ProtocolViolationException("event.keyPressed 缺少必要欄位 deviceId")
                    EventKeyPressed(
                        msgId = envelope.msgId,
                        deviceId = deviceId,
                        ts = envelope.ts,
                        keyCode = p.keyCode,
                        comboId = p.comboId,
                        deviceTs = p.deviceTs,
                        replyTo = envelope.replyTo,
                        v = envelope.v,
                    )
                }

                MessageTypes.ERROR -> {
                    val p = json.decodeFromJsonElement<PcErrorPayload>(envelope.payload)
                    PcError(
                        msgId = envelope.msgId,
                        replyTo = envelope.replyTo,
                        deviceId = envelope.deviceId,
                        ts = envelope.ts,
                        code = p.code,
                        message = p.message,
                        v = envelope.v,
                    )
                }

                else -> throw ProtocolViolationException("未知的訊息型別：${envelope.type}")
            }
        } catch (e: ProtocolViolationException) {
            throw e
        } catch (e: SerializationException) {
            throw ProtocolViolationException("訊息 ${envelope.type} payload 格式錯誤：${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw ProtocolViolationException("訊息 ${envelope.type} payload 內容錯誤：${e.message}", e)
        }
    }
}

@Serializable
private data class AgentHelloPayload(
    val deviceId: String,
    val authToken: String,
    val deviceInfo: DeviceInfo,
    val capabilities: List<String>,
)

@Serializable
private data class ServerWelcomePayload(
    val ok: Boolean,
    val serverVersion: String? = null,
    val heartbeatMs: Int = 5_000,
    val commandRegistryVersion: Int? = null,
    val telemetryIntervalMs: Int? = null,
)

@Serializable
private data class AgentPongPayload(
    val loadPct: Double? = null,
)

@Serializable
private data class TelemetryFramePayload(
    val cpu: List<CpuCoreTelemetry>,
    val gpu: GpuTelemetry? = null,
    val battery: BatteryTelemetry,
    val mem: MemoryTelemetry,
    val net: NetworkTelemetry,
)

@Serializable
private data class CmdRequestPayload(
    val cmd: String,
    val args: JsonObject = buildJsonObject {},
    val timeoutMs: Int = CommandRegistry.DEFAULT_TIMEOUT_MS,
)

@Serializable
private data class CmdResultPayload(
    val cmd: String,
    val ok: Boolean,
    val exitCode: Int? = null,
    val stdout: String? = null,
    val stderr: String? = null,
    val data: JsonObject? = null,
    val error: CmdErrorDetail? = null,
)

@Serializable
private data class CmdChunkPayload(
    val streamId: String,
    val seq: Int,
    val b64: String,
    val totalBytes: Long? = null,
)

@Serializable
private data class CmdChunkEndPayload(
    val streamId: String,
    val seq: Int,
    val b64: String = "",
    val totalBytes: Long? = null,
    val checksum: String,
)

@Serializable
private data class EventLogcatPayload(
    val subscriptionId: String,
    val level: String,
    val tag: String,
    val line: String,
)

@Serializable
private data class EventClipboardChangedPayload(
    val text: String,
    val deviceTs: Long,
)

@Serializable
private data class EventKeyEventPayload(
    val source: String,
    val combo: String,
    @SerialName("ts") val ts: Long,
)

@Serializable
private data class EventKeyPressedPayload(
    val keyCode: String,
    val comboId: String? = null,
    val deviceTs: Long,
)

@Serializable
private data class PcErrorPayload(
    val code: String,
    val message: String,
)
