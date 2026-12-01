package pc.core

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import pc.shared.protocol.AgentHello
import pc.shared.protocol.AgentPong
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.PcError
import pc.shared.protocol.ProtocolViolationException
import pc.shared.protocol.ServerPing
import pc.shared.protocol.ServerWelcome
import pc.shared.protocol.ShellExecArgs
import java.util.UUID

/**
 * 幻控桌面端 Ktor WebSocket 伺服器：
 * - 路由 `/pc` 接受 Android Agent 連線。
 * - 路由 `/api/devices` 與 `/api/devices/{deviceId}/shell` 提供本機 CLI／MCP 控制端點（同樣以 Token 驗證）。
 * - 第一幀強制驗證 `agent.hello` 與 Token；失敗回傳 `PcError(auth_denied)` 並以 close code `4401` 斷開。
 * - 驗證通過後回覆 `server.welcome` 並於 [DeviceManager] 登記為 `ONLINE`。
 * - 每條連線獨立啟動心跳協程，每 [heartbeatIntervalMs] 送 `server.ping`，超過 [heartbeatTimeoutMs] 無 pong 標記 `OFFLINE`（不主動斷線）。
 */
class PcServer(
    val tokenStore: TokenStore = TokenStore(),
    val deviceManager: DeviceManager = DeviceManager(),
    val commandRouter: CommandRouter = CommandRouter(deviceManager),
    val config: ServerConfig = ServerConfig(),
    private val heartbeatIntervalMs: Long = DEFAULT_HEARTBEAT_INTERVAL_MS,
    private val heartbeatTimeoutMs: Long = DEFAULT_HEARTBEAT_TIMEOUT_MS,
    private val serverVersion: String = SERVER_VERSION,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val onCmdResult: (CmdResult) -> Unit = { commandRouter.onResult(it) },
) {
    private var engine: EmbeddedServer<*, *>? = null

    val isRunning: Boolean
        get() = engine != null

    /**
     * 啟動內嵌 Ktor CIO 伺服器。
     */
    @Synchronized
    fun start(wait: Boolean = false) {
        if (engine != null) return
        tokenStore.getOrCreateToken()
        val server = embeddedServer(CIO, host = config.listenHost, port = config.port) {
            configureApplication(this)
        }
        server.start(wait = wait)
        engine = server
    }

    /**
     * 停止伺服器並清理裝置表。
     */
    @Synchronized
    fun stop(gracePeriodMillis: Long = 500, timeoutMillis: Long = 2_000) {
        engine?.stop(gracePeriodMillis, timeoutMillis)
        engine = null
        deviceManager.clear()
    }

    /**
     * 將 `/pc` WebSocket 與本機控制 API 路由掛載至指定的 Ktor [Application]。
     */
    fun configureApplication(application: Application) {
        application.install(WebSockets)
        application.routing {
            get(API_DEVICES_PATH) {
                val token = call.request.headers[HEADER_TOKEN].orEmpty()
                if (!tokenStore.verify(token)) {
                    call.respondText("Unauthorized", status = HttpStatusCode.Unauthorized)
                    return@get
                }
                val body = EnvelopeCodec.json.encodeToString(
                    ListSerializer(DeviceSnapshot.serializer()),
                    deviceManager.listDevices(),
                )
                call.respondText(body, ContentType.Application.Json)
            }

            post("/api/devices/{deviceId}/shell") {
                val token = call.request.headers[HEADER_TOKEN].orEmpty()
                if (!tokenStore.verify(token)) {
                    call.respondText("Unauthorized", status = HttpStatusCode.Unauthorized)
                    return@post
                }
                val deviceId = call.parameters["deviceId"].orEmpty()
                val rawBody = call.receiveText()
                val args = runCatching {
                    EnvelopeCodec.json.decodeFromString(ShellExecArgs.serializer(), rawBody)
                }.getOrElse {
                    call.respondText("Invalid ShellExecArgs", status = HttpStatusCode.BadRequest)
                    return@post
                }

                val result = commandRouter.execShell(
                    deviceId = deviceId,
                    command = args.command,
                    timeoutMs = args.timeoutMs ?: CommandRegistry.DEFAULT_TIMEOUT_MS,
                )
                val responseBody = EnvelopeCodec.json.encodeToString(
                    ShellApiResponse.serializer(),
                    ShellApiResponse.fromCmdResult(result),
                )
                call.respondText(responseBody, ContentType.Application.Json)
            }

            webSocket(WS_PATH) {
                val sendMutex = Mutex()
                val sendSafe: suspend (String) -> Unit = { text ->
                    sendMutex.withLock {
                        send(Frame.Text(text))
                    }
                }

                // 1. 讀取第一幀：必須為 agent.hello，未驗證前絕不派發任何命令
                val firstFrame = incoming.receiveCatching().getOrNull() as? Frame.Text
                if (firstFrame == null) {
                    close(CloseReason(CLOSE_CODE_AUTH_DENIED, "未收到 agent.hello"))
                    return@webSocket
                }

                val firstMsg = try {
                    EnvelopeCodec.decode(firstFrame.readText())
                } catch (e: ProtocolViolationException) {
                    val err = PcError(
                        msgId = idGenerator(),
                        ts = clockMs(),
                        code = ErrorCodes.PROTOCOL_VIOLATION,
                        message = e.message ?: "協議格式錯誤",
                    )
                    runCatching { sendSafe(EnvelopeCodec.encode(err)) }
                    close(CloseReason(CLOSE_CODE_AUTH_DENIED, "協議格式錯誤"))
                    return@webSocket
                }

                if (firstMsg !is AgentHello) {
                    val err = PcError(
                        msgId = idGenerator(),
                        replyTo = firstMsg.msgId,
                        deviceId = firstMsg.deviceId,
                        ts = clockMs(),
                        code = ErrorCodes.AUTH_DENIED,
                        message = "未驗證連線，首幀必須為 agent.hello",
                    )
                    runCatching { sendSafe(EnvelopeCodec.encode(err)) }
                    close(CloseReason(CLOSE_CODE_AUTH_DENIED, "未驗證連線"))
                    return@webSocket
                }

                if (!tokenStore.verify(firstMsg.authToken)) {
                    val err = PcError(
                        msgId = idGenerator(),
                        replyTo = firstMsg.msgId,
                        deviceId = firstMsg.deviceId,
                        ts = clockMs(),
                        code = ErrorCodes.AUTH_DENIED,
                        message = "Token 驗證失敗",
                    )
                    runCatching { sendSafe(EnvelopeCodec.encode(err)) }
                    close(CloseReason(CLOSE_CODE_AUTH_DENIED, "Token 驗證失敗"))
                    return@webSocket
                }

                // 2. 驗證通過：註冊裝置並回覆 server.welcome
                val now = clockMs()
                val session = DeviceSession(
                    deviceId = firstMsg.deviceId,
                    deviceInfo = firstMsg.deviceInfo,
                    capabilities = firstMsg.capabilities,
                    sendText = sendSafe,
                    lastPongMs = now,
                    status = DeviceStatus.ONLINE,
                )
                deviceManager.register(session)

                val welcome = ServerWelcome(
                    msgId = idGenerator(),
                    replyTo = firstMsg.msgId,
                    deviceId = firstMsg.deviceId,
                    ts = clockMs(),
                    ok = true,
                    serverVersion = serverVersion,
                    heartbeatMs = heartbeatIntervalMs.toInt(),
                    commandRegistryVersion = CommandRegistry.VERSION,
                )
                sendSafe(EnvelopeCodec.encode(welcome))

                // 3. 啟動每連線獨立心跳協程
                val heartbeatJob = launch {
                    while (isActive) {
                        delay(heartbeatIntervalMs)
                        val elapsed = clockMs() - session.lastPongMs
                        if (elapsed >= heartbeatTimeoutMs) {
                            deviceManager.markOffline(session.deviceId)
                        }
                        val ping = ServerPing(
                            msgId = idGenerator(),
                            ts = clockMs(),
                            deviceId = session.deviceId,
                        )
                        try {
                            sendSafe(EnvelopeCodec.encode(ping))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            break
                        }
                    }
                }

                // 4. 主接收迴圈
                try {
                    for (frame in incoming) {
                        if (frame !is Frame.Text) continue
                        val msg = try {
                            EnvelopeCodec.decode(frame.readText())
                        } catch (e: ProtocolViolationException) {
                            val err = PcError(
                                msgId = idGenerator(),
                                deviceId = session.deviceId,
                                ts = clockMs(),
                                code = ErrorCodes.PROTOCOL_VIOLATION,
                                message = e.message ?: "協議格式錯誤",
                            )
                            runCatching { sendSafe(EnvelopeCodec.encode(err)) }
                            continue
                        }

                        when (msg) {
                            is AgentPong -> deviceManager.recordPong(session.deviceId, clockMs())
                            is CmdResult -> onCmdResult(msg)
                            else -> Unit
                        }
                    }
                } finally {
                    heartbeatJob.cancel()
                    deviceManager.markOffline(session.deviceId)
                    deviceManager.remove(session.deviceId, session)
                }
            }
        }
    }

    companion object {
        const val WS_PATH: String = "/pc"
        const val API_DEVICES_PATH: String = "/api/devices"
        const val HEADER_TOKEN: String = "X-PC-Token"
        const val SERVER_VERSION: String = "0.1.0"
        const val CLOSE_CODE_AUTH_DENIED: Short = 4401
        const val DEFAULT_HEARTBEAT_INTERVAL_MS: Long = 5_000L
        const val DEFAULT_HEARTBEAT_TIMEOUT_MS: Long = 15_000L
    }
}
