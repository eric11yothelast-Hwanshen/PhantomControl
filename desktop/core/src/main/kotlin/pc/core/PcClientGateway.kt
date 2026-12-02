package pc.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import pc.shared.protocol.CmdErrorDetail
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.ShellExecArgs
import java.net.ConnectException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * CLI 無法連線至桌面伺服器時拋出之例外。
 */
class ServerNotRunningException(
    message: String = "無法連線至幻控桌面伺服器，請先啟動桌面 App。",
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * 本機控制 API 回傳之精簡命令結果 DTO。
 */
@Serializable
data class ShellApiResponse(
    val ok: Boolean,
    val exitCode: Int? = null,
    val stdout: String? = null,
    val stderr: String? = null,
    val error: CmdErrorDetail? = null,
) {
    fun toCmdResult(deviceId: String): CmdResult = CmdResult(
        msgId = "api",
        replyTo = "api",
        deviceId = deviceId,
        ts = System.currentTimeMillis(),
        cmd = CommandRegistry.SHELL_EXEC,
        ok = ok,
        exitCode = exitCode,
        stdout = stdout,
        stderr = stderr,
        error = error,
    )

    companion object {
        fun fromCmdResult(result: CmdResult): ShellApiResponse = ShellApiResponse(
            ok = result.ok,
            exitCode = result.exitCode,
            stdout = result.stdout,
            stderr = result.stderr,
            error = result.error,
        )
    }
}

/**
 * 本機控制 API `/api/devices/{deviceId}/apk-install` 請求 DTO（供 MCP loopback 閘道使用）。
 */
@Serializable
data class ApkInstallApiRequest(
    val apkPath: String,
    val grantPermissions: Boolean = false,
    val launchActivity: String? = null,
)

/**
 * CLI / 外部介面存取 `desktop:core` 的統一閘道介面（便於單元測試注入假實作）。
 */
interface PcClientGateway {
    suspend fun listDevices(): List<DeviceSnapshot>
    suspend fun execShell(
        deviceId: String,
        command: String,
        timeoutMs: Int = CommandRegistry.DEFAULT_TIMEOUT_MS,
    ): CmdResult

    fun getTokenAndPort(): Pair<String, Int>
}

/**
 * 透過本機 HTTP 控制 API 連線至執行中 [PcServer] 的預設實作。
 */
class HttpPcClientGateway(
    private val configStore: ServerConfigStore = ServerConfigStore(),
    private val tokenStore: TokenStore = TokenStore(),
    private val connectHost: String = "127.0.0.1",
) : PcClientGateway {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3))
        .build()

    override suspend fun listDevices(): List<DeviceSnapshot> {
        val config = configStore.loadOrCreate()
        val token = tokenStore.getOrCreateToken()
        val request = HttpRequest.newBuilder()
            .uri(URI.create("http://$connectHost:${config.port}${PcServer.API_DEVICES_PATH}"))
            .header(PcServer.HEADER_TOKEN, token)
            .GET()
            .build()

        val response = sendOrThrow(request)
        if (response.statusCode() != 200) {
            throw RuntimeException("查詢裝置失敗（HTTP ${response.statusCode()}）：${response.body()}")
        }
        return json.decodeFromString(ListSerializer(DeviceSnapshot.serializer()), response.body())
    }

    override suspend fun execShell(deviceId: String, command: String, timeoutMs: Int): CmdResult {
        val config = configStore.loadOrCreate()
        val token = tokenStore.getOrCreateToken()
        val body = json.encodeToString(
            ShellExecArgs.serializer(),
            ShellExecArgs(command = command, timeoutMs = timeoutMs),
        )
        val request = HttpRequest.newBuilder()
            .uri(URI.create("http://$connectHost:${config.port}/api/devices/$deviceId/shell"))
            .header(PcServer.HEADER_TOKEN, token)
            .header("Content-Type", "application/json")
            .timeout(Duration.ofMillis(timeoutMs.toLong() + 5_000L))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()

        val response = sendOrThrow(request)
        if (response.statusCode() != 200) {
            throw RuntimeException("執行命令失敗（HTTP ${response.statusCode()}）：${response.body()}")
        }
        val dto = json.decodeFromString(ShellApiResponse.serializer(), response.body())
        return dto.toCmdResult(deviceId)
    }

    override fun getTokenAndPort(): Pair<String, Int> {
        val config = configStore.loadOrCreate()
        val token = tokenStore.getOrCreateToken()
        return token to config.port
    }

    private fun sendOrThrow(request: HttpRequest): HttpResponse<String> = try {
        httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    } catch (e: ConnectException) {
        throw ServerNotRunningException(cause = e)
    } catch (e: Exception) {
        if (e.cause is ConnectException) {
            throw ServerNotRunningException(cause = e)
        }
        throw e
    }
}
