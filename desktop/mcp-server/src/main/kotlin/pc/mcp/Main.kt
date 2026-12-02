package pc.mcp

import kotlinx.coroutines.runBlocking
import pc.core.ServerConfigStore
import pc.core.TokenStore

/**
 * 幻控 PhantomControl MCP Server 入口點（stdio 模式）：
 * 透過本機 loopback HTTP 閘道連接執行中的桌面端 `PcServer`（不再內嵌自啟伺服器，避免與戰情室搶埠）。
 * 所有診斷日誌皆輸出至 stderr，確保 stdout 僅包含合法 JSON-RPC 幀。
 */
fun main() = runBlocking {
    val configStore = ServerConfigStore()
    val config = configStore.loadOrCreate()
    val tokenStore = TokenStore()
    val connectHost = if (config.apiListenHost == "0.0.0.0" || config.apiListenHost == "::") {
        "127.0.0.1"
    } else {
        config.apiListenHost
    }

    System.err.println(
        "[MCP] PhantomControl MCP Server (${McpServer.SERVER_VERSION}) 已啟動，" +
            "透過 loopback HTTP 閘道連接 http://$connectHost:${config.port}",
    )

    val backend = HttpMcpCoreBackend(
        configStore = configStore,
        tokenStore = tokenStore,
        connectHost = connectHost,
    )
    val mcpServer = McpServer(backend)
    mcpServer.runStdio(
        input = System.`in`.bufferedReader(),
        output = System.out.bufferedWriter(),
    )
}
