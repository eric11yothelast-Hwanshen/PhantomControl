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
import pc.shared.protocol.CmdChunk
import pc.shared.protocol.CmdChunkEnd
import pc.shared.protocol.CmdErrorDetail
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.EventClipboardChanged
import pc.shared.protocol.EventKeyPressed
import pc.shared.protocol.EventLogcat
import pc.shared.protocol.PcError
import pc.shared.protocol.ProtocolViolationException
import pc.shared.protocol.ServerPing
import pc.shared.protocol.ServerWelcome
import pc.shared.protocol.ShellExecArgs
import pc.shared.protocol.TelemetryFrame
import java.util.UUID

/**
 * 幻控桌面端 Ktor WebSocket 伺服器：
 * - 路由 `/pc` 接受 Android Agent 連線（依 `config.listenHost` 綁定）。
 * - 路由 `/api/...` 提供本機 CLI／MCP 控制端點（僅限 `config.apiListenHost`／loopback 且以 Token 驗證）。
 * - 第一幀強制驗證 `agent.hello` 與 Token；失敗回傳 `PcError(auth_denied)` 並以 close code `4401` 斷開。
 * - 驗證通過後回覆 `server.welcome` 並於 [DeviceManager] 登記為 `ONLINE`。
 * - 每條連線獨立啟動心跳協程，每 [heartbeatIntervalMs] 送 `server.ping`，超過 [heartbeatTimeoutMs] 無 pong 標記 `OFFLINE`（不主動斷線）。
 */
class PcServer(
    val tokenStore: TokenStore = TokenStore(),
    val deviceManager: DeviceManager = DeviceManager(),
    val commandRouter: CommandRouter = CommandRouter(deviceManager),
    val telemetryStore: TelemetryStore = TelemetryStore(),
    val logcatBuffer: LogcatBuffer = LogcatBuffer(),
    val config: ServerConfig = ServerConfig(),
    private val heartbeatIntervalMs: Long = DEFAULT_HEARTBEAT_INTERVAL_MS,
    private val heartbeatTimeoutMs: Long = DEFAULT_HEARTBEAT_TIMEOUT_MS,
    private val telemetryIntervalMs: Int = DEFAULT_TELEMETRY_INTERVAL_MS,
    private val serverVersion: String = SERVER_VERSION,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val onCmdResult: (CmdResult) -> Unit = { commandRouter.onResult(it) },
    private val onClipboardChanged: suspend (EventClipboardChanged) -> Unit = {},
    private val onKeyPressed: suspend (EventKeyPressed) -> Unit = {},
    private val onAgentChunk: (CmdChunk) -> Unit = {},
    private val onAgentChunkEnd: (CmdChunkEnd) -> Unit = {},
    private val dangerousCommandFilter: DangerousCommandFilter = commandRouter.dangerousCommandFilter,
    private val mdnsAdvertiser: MdnsAdvertiser? = null,
    private val serverNameProvider: () -> String = { LocalNetworkInfo.getHostDisplayName() },
) {
    private var engine: EmbeddedServer<*, *>? = null
    private var apiEngine: EmbeddedServer<*, *>? = null

    @Volatile
    var lastStartError: String? = null
        private set

    val isRunning: Boolean
        get() = engine != null

    /**
     * 啟動內嵌 Ktor CIO 伺服器。
     * 若 `listenHost` 為特定非萬用介面且與 `apiListenHost` 不同，將分離綁定 WS 與本機 API 伺服器；
     * 若 `listenHost` 為 `0.0.0.0` 或與 `apiListenHost` 相同，則共用埠位並於 `/api/...` 強制檢查 loopback 位址。
     */
    @Synchronized
    fun start(wait: Boolean = false) {
        if (engine != null) return
        lastStartError = null
        tokenStore.getOrCreateToken()

        val separateApiServer =
            config.listenHost != "0.0.0.0" &&
                config.listenHost != "::" &&
                !config.listenHost.equals(config.apiListenHost, ignoreCase = true)

        try {
            if (separateApiServer) {
                val wsServer = embeddedServer(CIO, host = config.listenHost, port = config.port) {
                    configureWebSocketRoutes(this)
                }
                val localApiServer = embeddedServer(CIO, host = config.apiListenHost, port = config.port) {
                    configureApiRoutes(this)
                }
                localApiServer.start(wait = false)
                wsServer.start(wait = wait)
                apiEngine = localApiServer
                engine = wsServer
            } else {
                val server = embeddedServer(CIO, host = config.listenHost, port = config.port) {
                    configureApplication(this)
                }
                server.start(wait = wait)
                engine = server
            }
            mdnsAdvertiser?.start(port = config.port, serverName = serverNameProvider())
        } catch (e: Exception) {
            apiEngine?.stop(200, 500)
            apiEngine = null
            engine?.stop(200, 500)
            engine = null
            mdnsAdvertiser?.stop()
            lastStartError = formatStartError(e, config.port)
            throw e
        }
    }

    /**
     * 停止伺服器並清理裝置表。
     */
    @Synchronized
    fun stop(gracePeriodMillis: Long = 500, timeoutMillis: Long = 2_000) {
        mdnsAdvertiser?.stop()
        apiEngine?.stop(gracePeriodMillis, timeoutMillis)
        apiEngine = null
        engine?.stop(gracePeriodMillis, timeoutMillis)
        engine = null
        deviceManager.clear()
    }

    private fun formatStartError(error: Throwable, port: Int): String {
        val chain = generateSequence(error) { it.cause }
        val isBindError = chain.any {
            it is java.net.BindException ||
                it.message?.contains("Address already in use", ignoreCase = true) == true
        }
        return if (isBindError) {
            "埠 $port 已被其他程式占用，請關閉占用程式或改用其他埠號。"
        } else {
            "伺服器啟動失敗：${error.message ?: error::class.simpleName}"
        }
    }

    /**
     * 將 `/pc` WebSocket 與本機控制 API 路由掛載至指定的 Ktor [Application]。
     */
    fun configureApplication(application: Application) {
        configureWebSocketRoutes(application)
        configureApiRoutes(application)
    }

    private suspend fun guardLocalApi(call: io.ktor.server.application.ApplicationCall): Boolean {
        val remoteHost = call.request.local.remoteAddress
        if (!isAllowedApiHost(remoteHost, config.apiListenHost)) {
            call.respondText("Forbidden: API only allows loopback", status = HttpStatusCode.Forbidden)
            return false
        }
        val token = call.request.headers[HEADER_TOKEN].orEmpty()
        if (!tokenStore.verify(token)) {
            call.respondText("Unauthorized", status = HttpStatusCode.Unauthorized)
            return false
        }
        return true
    }

    internal fun configureApiRoutes(application: Application) {
        application.routing {
            get(API_DEVICES_PATH) {
                if (!guardLocalApi(call)) return@get
                val body = EnvelopeCodec.json.encodeToString(
                    ListSerializer(DeviceSnapshot.serializer()),
                    deviceManager.listDevices(),
                )
                call.respondText(body, ContentType.Application.Json)
            }

            post("/api/devices/{deviceId}/shell") {
                if (!guardLocalApi(call)) return@post
                val deviceId = call.parameters["deviceId"].orEmpty()
                val rawBody = call.receiveText()
                val args = runCatching {
                    EnvelopeCodec.json.decodeFromString(ShellExecArgs.serializer(), rawBody)
                }.getOrElse {
                    call.respondText("Invalid ShellExecArgs", status = HttpStatusCode.BadRequest)
                    return@post
                }

                val decision = dangerousCommandFilter.check(args.command)
                if (!decision.allowed) {
                    val blocked = ShellApiResponse(
                        ok = false,
                        error = CmdErrorDetail(
                            code = ErrorCodes.UNSUPPORTED,
                            message = decision.reason ?: "安全原則攔截：禁止執行危險指令",
                        ),
                    )
                    val responseBody = EnvelopeCodec.json.encodeToString(
                        ShellApiResponse.serializer(),
                        blocked,
                    )
                    call.respondText(responseBody, ContentType.Application.Json)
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

            get("/api/devices/{deviceId}/telemetry") {
                if (!guardLocalApi(call)) return@get
                val deviceId = call.parameters["deviceId"].orEmpty()
                val windowSeconds = call.request.queryParameters["windowSeconds"]?.toIntOrNull() ?: 0
                if (windowSeconds < 0) {
                    call.respondText("windowSeconds must be >= 0", status = HttpStatusCode.BadRequest)
                    return@get
                }
                val history = telemetryStore.getHistory(deviceId)
                if (history == null) {
                    call.respondText("No telemetry for device $deviceId", status = HttpStatusCode.NotFound)
                    return@get
                }
                val body = if (windowSeconds == 0) {
                    val latest = history.latest
                    if (latest == null) {
                        call.respondText("No latest telemetry for device $deviceId", status = HttpStatusCode.NotFound)
                        return@get
                    }
                    EnvelopeCodec.encode(latest)
                } else {
                    val frames = history.realtimeFrames
                    val filtered = if (frames.isEmpty()) {
                        emptyList()
                    } else {
                        val cutoff = frames.last().ts - windowSeconds.toLong() * 1_000L
                        frames.filter { it.ts >= cutoff }
                    }
                    filtered.joinToString(prefix = "[", postfix = "]") { EnvelopeCodec.encode(it) }
                }
                call.respondText(body, ContentType.Application.Json)
            }

            post("/api/devices/{deviceId}/apk-install") {
                if (!guardLocalApi(call)) return@post
                val deviceId = call.parameters["deviceId"].orEmpty()
                val req = runCatching {
                    EnvelopeCodec.json.decodeFromString(ApkInstallApiRequest.serializer(), call.receiveText())
                }.getOrElse {
                    call.respondText("Invalid ApkInstallApiRequest", status = HttpStatusCode.BadRequest)
                    return@post
                }
                val apkSession = ApkUploadSession(deviceManager, commandRouter)
                val (installRes, _) = apkSession.uploadAndInstall(
                    deviceId = deviceId,
                    apkFile = java.io.File(req.apkPath),
                    grantPermissions = req.grantPermissions,
                )
                if (!installRes.ok) {
                    val responseBody = EnvelopeCodec.json.encodeToString(
                        ShellApiResponse.serializer(),
                        ShellApiResponse.fromCmdResult(installRes),
                    )
                    call.respondText(responseBody, ContentType.Application.Json, status = HttpStatusCode.BadGateway)
                    return@post
                }
                val activity = req.launchActivity?.trim()?.takeIf { it.isNotEmpty() }
                if (activity != null) {
                    commandRouter.execShell(deviceId = deviceId, command = "am start -n $activity")
                }
                val responseBody = EnvelopeCodec.json.encodeToString(
                    ShellApiResponse.serializer(),
                    ShellApiResponse.fromCmdResult(installRes),
                )
                call.respondText(responseBody, ContentType.Application.Json)
            }

            get("/api/devices/{deviceId}/logcat") {
                if (!guardLocalApi(call)) return@get
                val deviceId = call.parameters["deviceId"].orEmpty()
                val filter = call.request.queryParameters["filter"]?.takeIf { it.isNotBlank() }
                val lines = (call.request.queryParameters["lines"]?.toIntOrNull() ?: 200).coerceIn(1, 5_000)
                val service = LogcatService(commandRouter, logcatBuffer)
                var tempSubId: String? = null
                val events = try {
                    if (!logcatBuffer.hasLogsForDevice(deviceId)) {
                        val (subRes, subId) = service.subscribe(deviceId = deviceId, filter = filter)
                        if (subRes.ok && subId != null) {
                            tempSubId = subId
                            delay(500L)
                        }
                    }
                    logcatBuffer.query(deviceId = deviceId, keyword = filter, limit = lines)
                } finally {
                    tempSubId?.let { id -> runCatching { service.unsubscribe(deviceId, id) } }
                }
                val body = events.joinToString(prefix = "[", postfix = "]") { EnvelopeCodec.encode(it) }
                call.respondText(body, ContentType.Application.Json)
            }

            post("/api/devices/{deviceId}/ui-hierarchy") {
                if (!guardLocalApi(call)) return@post
                val deviceId = call.parameters["deviceId"].orEmpty()
                val args = runCatching {
                    EnvelopeCodec.json.decodeFromString(pc.shared.protocol.UiHierarchyArgs.serializer(), call.receiveText())
                }.getOrElse {
                    pc.shared.protocol.UiHierarchyArgs(format = "xml")
                }
                val jsonArgs = EnvelopeCodec.json.encodeToJsonElement(
                    pc.shared.protocol.UiHierarchyArgs.serializer(),
                    args,
                ) as kotlinx.serialization.json.JsonObject
                val result = commandRouter.dispatch(
                    deviceId = deviceId,
                    cmd = CommandRegistry.UI_HIERARCHY,
                    args = jsonArgs,
                    timeoutMs = 20_000,
                )
                if (!result.ok) {
                    call.respondText(result.error?.message ?: "傾印 UI 節點樹失敗", status = HttpStatusCode.BadGateway)
                    return@post
                }
                val dataBody = result.data?.toString() ?: "{}"
                call.respondText(dataBody, ContentType.Application.Json)
            }

            get("/api/devices/{deviceId}/processes") {
                if (!guardLocalApi(call)) return@get
                val deviceId = call.parameters["deviceId"].orEmpty()
                val service = ProcessControlService(commandRouter)
                val (res, processes) = service.getProcesses(deviceId)
                if (!res.ok) {
                    call.respondText(res.error?.message ?: "查詢行程失敗", status = HttpStatusCode.BadGateway)
                    return@get
                }
                val body = EnvelopeCodec.json.encodeToString(
                    pc.shared.protocol.ProcSnapshotResult.serializer(),
                    pc.shared.protocol.ProcSnapshotResult(scope = "meminfo", processes = processes),
                )
                call.respondText(body, ContentType.Application.Json)
            }

            get("/api/devices/{deviceId}/appops") {
                if (!guardLocalApi(call)) return@get
                val deviceId = call.parameters["deviceId"].orEmpty()
                val pkg = call.request.queryParameters["pkg"].orEmpty()
                if (pkg.isBlank()) {
                    call.respondText("Missing query parameter: pkg", status = HttpStatusCode.BadRequest)
                    return@get
                }
                val service = ProcessControlService(commandRouter)
                val (res, ops) = service.queryAppOps(deviceId, pkg)
                if (!res.ok) {
                    call.respondText(res.error?.message ?: "查詢 AppOps 失敗", status = HttpStatusCode.BadGateway)
                    return@get
                }
                val body = EnvelopeCodec.json.encodeToString(
                    pc.shared.protocol.AppOpsQueryResult.serializer(),
                    pc.shared.protocol.AppOpsQueryResult(packageName = pkg, ops = ops),
                )
                call.respondText(body, ContentType.Application.Json)
            }

            post("/api/devices/{deviceId}/appops-set") {
                if (!guardLocalApi(call)) return@post
                val deviceId = call.parameters["deviceId"].orEmpty()
                val rawBody = call.receiveText()
                val args = runCatching {
                    EnvelopeCodec.json.decodeFromString(pc.shared.protocol.AppOpsSetArgs.serializer(), rawBody)
                }.getOrElse {
                    call.respondText("Invalid AppOpsSetArgs", status = HttpStatusCode.BadRequest)
                    return@post
                }
                val service = ProcessControlService(commandRouter)
                val res = service.setAppOp(deviceId, args.packageName, args.op, args.mode)
                val responseBody = EnvelopeCodec.json.encodeToString(
                    ShellApiResponse.serializer(),
                    ShellApiResponse.fromCmdResult(res),
                )
                call.respondText(responseBody, ContentType.Application.Json)
            }
        }
    }

    internal fun configureWebSocketRoutes(application: Application) {
        application.install(WebSockets)
        application.routing {

            webSocket(WS_PATH) {
                val sendMutex = Mutex()
                val sendSafe: suspend (String) -> Unit = { text ->
                    sendMutex.withLock {
                        send(Frame.Text(text))
                    }
                }

                // 1. 讀取第一幀：必須於逾時內收到 agent.hello，未驗證前絕不派發任何命令
                val firstFrame = kotlinx.coroutines.withTimeoutOrNull(HANDSHAKE_TIMEOUT_MS) {
                    incoming.receiveCatching().getOrNull() as? Frame.Text
                }
                if (firstFrame == null) {
                    close(CloseReason(CLOSE_CODE_AUTH_DENIED, "未於時限內收到 agent.hello"))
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
                    telemetryIntervalMs = telemetryIntervalMs,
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
                            is TelemetryFrame -> telemetryStore.record(msg)
                            is EventLogcat -> logcatBuffer.record(msg)
                            is EventClipboardChanged -> onClipboardChanged(msg)
                            is EventKeyPressed -> onKeyPressed(msg)
                            is CmdChunk -> onAgentChunk(msg)
                            is CmdChunkEnd -> onAgentChunkEnd(msg)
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
        const val SERVER_VERSION: String = "0.2.0"
        const val CLOSE_CODE_AUTH_DENIED: Short = 4401
        const val DEFAULT_HEARTBEAT_INTERVAL_MS: Long = 5_000L
        const val DEFAULT_HEARTBEAT_TIMEOUT_MS: Long = 15_000L
        const val DEFAULT_TELEMETRY_INTERVAL_MS: Int = 1_000
        const val HANDSHAKE_TIMEOUT_MS: Long = 10_000L

        private val LOOPBACK_HOSTS: Set<String> = setOf(
            "127.0.0.1",
            "localhost",
            "::1",
            "0:0:0:0:0:0:0:1",
            "[::1]",
        )

        /**
         * 檢查 HTTP `/api/...` 請求來源是否為 loopback 或符合設定之 `apiListenHost`。
         */
        fun isAllowedApiHost(remoteHost: String, apiListenHost: String): Boolean {
            val normalized = remoteHost.trim().lowercase()
            if (normalized in LOOPBACK_HOSTS) return true
            if (normalized.startsWith("127.")) return true
            val configured = apiListenHost.trim().lowercase()
            return configured != "0.0.0.0" && configured != "::" && normalized == configured
        }
    }
}
