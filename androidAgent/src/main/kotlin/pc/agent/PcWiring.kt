package pc.agent

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pc.shared.protocol.AgentHello
import pc.shared.protocol.AgentPong
import pc.shared.protocol.CmdErrorDetail
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.PcError
import pc.shared.protocol.PcMessage
import pc.shared.protocol.ServerPing
import pc.shared.protocol.ServerWelcome
import java.util.UUID

/**
 * WebSocket 連線即時狀態（供 UI 顯示與狀態機測試）。
 */
sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    data object Authenticating : ConnectionState
    data class Connected(val serverVersion: String?, val heartbeatMs: Int) : ConnectionState
    data class AuthFailed(val reason: String) : ConnectionState
    data class Reconnecting(val attempt: Int, val nextDelayMs: Long, val lastError: String?) : ConnectionState
}

/**
 * 抽象化單一 WebSocket 連線介面，讓狀態機可於 JVM 注入假連線進行測試。
 */
interface PcWsSession {
    suspend fun sendText(text: String)
    suspend fun receiveTextOrNull(): String?
    suspend fun closeCode(): Short?
    suspend fun close(code: Short = CloseReason.Codes.NORMAL.code, reason: String = "")
}

/**
 * 抽象化 WebSocket 傳輸層工廠。
 */
interface PcWsTransport {
    suspend fun connect(url: String): PcWsSession
}

/**
 * Ktor CIO WebSocket 實作。
 */
class KtorWsTransport(
    private val client: HttpClient = HttpClient(CIO) {
        install(WebSockets)
    },
) : PcWsTransport {

    override suspend fun connect(url: String): PcWsSession {
        val ws = client.webSocketSession(urlString = url)
        return KtorPcWsSession(ws)
    }

    fun closeClient() {
        client.close()
    }

    private class KtorPcWsSession(private val session: DefaultWebSocketSession) : PcWsSession {
        override suspend fun sendText(text: String) {
            session.send(Frame.Text(text))
        }

        override suspend fun receiveTextOrNull(): String? {
            while (true) {
                val frame = session.incoming.receiveCatching().getOrNull() ?: return null
                if (frame is Frame.Text) {
                    return frame.readText()
                }
            }
        }

        override suspend fun closeCode(): Short? =
            runCatching { session.closeReason.await()?.code }.getOrNull()

        override suspend fun close(code: Short, reason: String) {
            runCatching { session.close(CloseReason(code, reason)) }
        }
    }
}

/**
 * 指數退避計算（1s → 2s → 4s → … → 30s 上限），成功連線後重置。
 */
class ExponentialBackoff(
    private val initialDelayMs: Long = 1_000L,
    private val maxDelayMs: Long = 30_000L,
) {
    private var attempt: Int = 0

    fun nextDelayMs(): Long {
        val shift = attempt.coerceAtMost(10)
        val delayMs = (initialDelayMs shl shift).coerceAtMost(maxDelayMs)
        attempt += 1
        return delayMs
    }

    fun currentAttempt(): Int = attempt

    fun reset() {
        attempt = 0
    }
}

/**
 * Android Agent WebSocket 通訊接線與狀態機：
 * - 連線後第一幀送出 `agent.hello`（攜帶 `authToken`、`deviceInfo`、`capabilities`）。
 * - 收到 `server.welcome(ok=true)` 後進入已連線狀態並重置退避。
 * - 收到 `server.welcome(ok=false)`、`PcError(auth_denied)` 或 close code `4401` 時標記驗證失敗並指數退避重連。
 * - 收到 `server.ping` 時即時回覆 `agent.pong`。
 * - 收到 `cmd.request` 時委派給 [commandHandler] 並回傳 `cmd.result`。
 */
class PcWiring(
    private val transport: PcWsTransport = KtorWsTransport(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val backoff: ExponentialBackoff = ExponentialBackoff(),
    private val commandHandler: suspend (CmdRequest) -> CmdResult = { req ->
        CmdResult(
            msgId = UUID.randomUUID().toString(),
            replyTo = req.msgId,
            deviceId = req.deviceId,
            ts = System.currentTimeMillis(),
            cmd = req.cmd,
            ok = false,
            error = CmdErrorDetail(
                code = ErrorCodes.CAPABILITY_MISSING,
                message = "尚未綁定高權限服務",
            ),
        )
    },
) {
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private var connectionJob: Job? = null

    fun start(
        scope: CoroutineScope,
        config: AgentConnectionConfig,
        deviceId: String,
        deviceInfo: DeviceInfo,
        capabilities: List<String> = Capabilities.V1,
    ) {
        stop()
        backoff.reset()
        connectionJob = scope.launch {
            runLoop(config, deviceId, deviceInfo, capabilities)
        }
    }

    fun stop() {
        connectionJob?.cancel()
        connectionJob = null
        _state.value = ConnectionState.Disconnected
    }

    /**
     * 執行單次連線生命週期（供狀態機迴圈與單元測試使用）。
     * @return 本次連線結束原因說明
     */
    internal suspend fun runSingleSession(
        config: AgentConnectionConfig,
        deviceId: String,
        deviceInfo: DeviceInfo,
        capabilities: List<String>,
    ): String? {
        val url = "ws://${config.host}:${config.port}/pc"
        _state.value = ConnectionState.Connecting
        val session = transport.connect(url)

        try {
            _state.value = ConnectionState.Authenticating
            val hello = AgentHello(
                msgId = idGenerator(),
                deviceId = deviceId,
                ts = clockMs(),
                authToken = config.authToken,
                deviceInfo = deviceInfo,
                capabilities = capabilities,
            )
            session.sendText(EnvelopeCodec.encode(hello))

            val firstRaw = session.receiveTextOrNull()
            if (firstRaw == null) {
                val closeCode = session.closeCode()
                if (closeCode == CLOSE_CODE_AUTH_DENIED) {
                    val reason = "驗證失敗（Token 無效，4401）"
                    _state.value = ConnectionState.AuthFailed(reason)
                    return reason
                }
                return "伺服器在握手完成前關閉連線（code=$closeCode）"
            }

            when (val firstMsg = EnvelopeCodec.decode(firstRaw)) {
                is ServerWelcome -> {
                    if (!firstMsg.ok) {
                        val reason = "伺服器拒絕註冊（server.welcome.ok=false）"
                        _state.value = ConnectionState.AuthFailed(reason)
                        session.close()
                        return reason
                    }
                    backoff.reset()
                    _state.value = ConnectionState.Connected(
                        serverVersion = firstMsg.serverVersion,
                        heartbeatMs = firstMsg.heartbeatMs,
                    )
                }

                is PcError -> {
                    val reason = if (firstMsg.code == ErrorCodes.AUTH_DENIED) {
                        "驗證失敗：${firstMsg.message}"
                    } else {
                        "伺服器錯誤（${firstMsg.code}）：${firstMsg.message}"
                    }
                    if (firstMsg.code == ErrorCodes.AUTH_DENIED) {
                        _state.value = ConnectionState.AuthFailed(reason)
                    }
                    session.close()
                    return reason
                }

                else -> {
                    session.close()
                    return "握手預期收到 server.welcome，卻收到 ${firstMsg.type}"
                }
            }

            // 進入主訊息迴圈
            while (true) {
                val raw = session.receiveTextOrNull() ?: break
                val msg: PcMessage = runCatching { EnvelopeCodec.decode(raw) }.getOrNull() ?: continue
                when (msg) {
                    is ServerPing -> {
                        val pong = AgentPong(
                            msgId = idGenerator(),
                            replyTo = msg.msgId,
                            deviceId = deviceId,
                            ts = clockMs(),
                        )
                        session.sendText(EnvelopeCodec.encode(pong))
                    }

                    is CmdRequest -> {
                        val result = commandHandler(msg)
                        session.sendText(EnvelopeCodec.encode(result))
                    }

                    is PcError -> {
                        if (msg.code == ErrorCodes.AUTH_DENIED) {
                            val reason = "驗證失效：${msg.message}"
                            _state.value = ConnectionState.AuthFailed(reason)
                            session.close()
                            return reason
                        }
                    }

                    else -> Unit
                }
            }

            val closeCode = session.closeCode()
            if (closeCode == CLOSE_CODE_AUTH_DENIED) {
                val reason = "驗證失敗（4401）"
                _state.value = ConnectionState.AuthFailed(reason)
                return reason
            }
            return "連線已中斷（code=$closeCode）"
        } finally {
            session.close()
        }
    }

    private suspend fun runLoop(
        config: AgentConnectionConfig,
        deviceId: String,
        deviceInfo: DeviceInfo,
        capabilities: List<String>,
    ) {
        while (true) {
            val errorMsg = try {
                runSingleSession(config, deviceId, deviceInfo, capabilities)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "連線例外：${e.message ?: e::class.simpleName}"
            }

            val delayMs = backoff.nextDelayMs()
            val attempt = backoff.currentAttempt()
            if (_state.value !is ConnectionState.AuthFailed) {
                _state.value = ConnectionState.Reconnecting(
                    attempt = attempt,
                    nextDelayMs = delayMs,
                    lastError = errorMsg,
                )
            }
            delayFn(delayMs)
        }
    }

    companion object {
        const val CLOSE_CODE_AUTH_DENIED: Short = 4401
    }
}
