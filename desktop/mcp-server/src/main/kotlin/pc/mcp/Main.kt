package pc.mcp

import kotlinx.coroutines.runBlocking
import pc.core.ApkUploadSession
import pc.core.CommandRouter
import pc.core.DeviceManager
import pc.core.LogcatBuffer
import pc.core.LogcatService
import pc.core.PcServer
import pc.core.ServerConfigStore
import pc.core.TelemetryStore
import pc.core.TokenStore

/**
 * 幻控 PhantomControl MCP Server 入口點（stdio 模式）：
 * 內嵌 `desktop:core` 並以 `~/.phantomcontrol/` 設定啟動 WS 伺服器，
 * 透過 stdin/stdout 與 AI Agent 客戶端進行 MCP 2025-11-25 協議溝通。
 * 所有診斷日誌皆輸出至 stderr，確保 stdout 僅包含合法 JSON-RPC 幀。
 */
fun main() = runBlocking {
    val configStore = ServerConfigStore()
    val config = configStore.loadOrCreate()
    val tokenStore = TokenStore()
    val deviceManager = DeviceManager()
    val commandRouter = CommandRouter(deviceManager)
    val telemetryStore = TelemetryStore()
    val logcatBuffer = LogcatBuffer()
    val logcatService = LogcatService(commandRouter, logcatBuffer)
    val apkUploadSession = ApkUploadSession(deviceManager, commandRouter)

    val wsServer = PcServer(
        tokenStore = tokenStore,
        deviceManager = deviceManager,
        commandRouter = commandRouter,
        telemetryStore = telemetryStore,
        logcatBuffer = logcatBuffer,
        config = config,
    )

    try {
        wsServer.start(wait = false)
        System.err.println("[MCP] PhantomControl MCP Server (${McpServer.SERVER_VERSION}) 已啟動，WS 監聽 ${config.listenHost}:${config.port}")
        val backend = EmbeddedMcpCoreBackend(
            deviceManager = deviceManager,
            commandRouter = commandRouter,
            telemetryStore = telemetryStore,
            logcatService = logcatService,
            apkUploadSession = apkUploadSession,
        )
        val mcpServer = McpServer(backend)
        mcpServer.runStdio(
            input = System.`in`.bufferedReader(),
            output = System.out.bufferedWriter(),
        )
    } finally {
        wsServer.stop()
    }
}
