package pc.mcp

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import pc.core.ApkInstallApiRequest
import pc.core.DangerousCommandFilter
import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.core.PcServer
import pc.core.ServerConfigStore
import pc.core.ShellApiResponse
import pc.core.TokenStore
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.EventLogcat
import pc.shared.protocol.ShellExecArgs
import pc.shared.protocol.TelemetryFrame
import pc.shared.protocol.UiHierarchyArgs
import java.net.ConnectException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

/**
 * 透過本機 loopback HTTP 閘道連接執行中桌面 [PcServer] 的 MCP 後端：
 * - 不內嵌自啟 [PcServer]，徹底避免與桌面戰情室搶埠。
 * - 所有危險指令仍經 core 層 [DangerousCommandFilter] 攔截。
 */
class HttpMcpCoreBackend(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val dangerousCommandFilter: DangerousCommandFilter = DangerousCommandFilter(),
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3))
        .build(),
) : McpCoreBackend {

    constructor(
        configStore: ServerConfigStore = ServerConfigStore(),
        tokenStore: TokenStore = TokenStore(),
        connectHost: String = "127.0.0.1",
    ) : this(
        baseUrlProvider = {
            val cfg = configStore.loadOrCreate()
            "http://$connectHost:${cfg.port}"
        },
        tokenProvider = { tokenStore.getOrCreateToken() },
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override suspend fun listDevices(): JsonElement {
        val resp = sendGet("${baseUrlProvider()}${PcServer.API_DEVICES_PATH}")
        ensureSuccess(resp, "查詢裝置失敗")
        val devices = json.decodeFromString(ListSerializer(DeviceSnapshot.serializer()), resp.body())
        return buildJsonArray {
            for (d in devices) {
                add(
                    buildJsonObject {
                        put("deviceId", d.deviceId)
                        put("model", d.deviceInfo.model)
                        put("androidVersion", d.deviceInfo.androidVersion)
                        put("online", d.status == DeviceStatus.ONLINE)
                        put(
                            "capabilities",
                            buildJsonArray { d.capabilities.forEach { add(JsonPrimitive(it)) } },
                        )
                        put("lastSeenTs", d.lastPongMs)
                    },
                )
            }
        }
    }

    override suspend fun getDeviceTelemetry(deviceId: String, windowSeconds: Int): JsonElement {
        if (windowSeconds < 0) {
            throw McpProtocolException(EmbeddedMcpCoreBackend.ERR_INVALID_PARAMS, "windowSeconds 不得為負數：$windowSeconds")
        }
        val resp = sendGet("${baseUrlProvider()}/api/devices/${encodeSegment(deviceId)}/telemetry?windowSeconds=$windowSeconds")
        ensureSuccess(resp, "查詢遙測失敗")
        return json.parseToJsonElement(resp.body())
    }

    override suspend fun installApk(
        deviceId: String,
        apkPath: String,
        grantPermissions: Boolean,
        launchActivity: String?,
    ): JsonElement {
        val trimmedActivity = launchActivity?.trim()?.takeIf { it.isNotEmpty() }
        if (trimmedActivity != null && !EmbeddedMcpCoreBackend.LAUNCH_ACTIVITY_REGEX.matches(trimmedActivity)) {
            throw McpProtocolException(
                EmbeddedMcpCoreBackend.ERR_INVALID_PARAMS,
                "launchActivity 格式無效或含不安全字元：$trimmedActivity",
            )
        }
        val payload = json.encodeToString(
            ApkInstallApiRequest.serializer(),
            ApkInstallApiRequest(
                apkPath = apkPath,
                grantPermissions = grantPermissions,
                launchActivity = trimmedActivity,
            ),
        )
        val resp = sendPost("${baseUrlProvider()}/api/devices/${encodeSegment(deviceId)}/apk-install", payload, timeoutMs = 120_000)
        ensureSuccess(resp, "APK 安裝失敗")
        return buildJsonObject {
            put("ok", true)
            put("installed", true)
        }
    }

    override suspend fun execShizukuShell(deviceId: String, command: String, timeoutMs: Int): JsonElement {
        if (command.isBlank()) {
            throw McpProtocolException(EmbeddedMcpCoreBackend.ERR_INVALID_PARAMS, "command 不得為空")
        }
        val decision = dangerousCommandFilter.check(command)
        if (!decision.allowed) {
            throw McpProtocolException(
                EmbeddedMcpCoreBackend.ERR_SECURITY_BLOCKED,
                decision.reason ?: "安全原則攔截：禁止執行危險指令",
            )
        }
        val effectiveTimeout = timeoutMs.coerceIn(1_000, 120_000)
        val payload = json.encodeToString(
            ShellExecArgs.serializer(),
            ShellExecArgs(command = command, timeoutMs = effectiveTimeout),
        )
        val resp = sendPost(
            url = "${baseUrlProvider()}/api/devices/${encodeSegment(deviceId)}/shell",
            jsonBody = payload,
            timeoutMs = effectiveTimeout + 5_000,
        )
        ensureSuccess(resp, "執行 shell 指令失敗")
        val dto = json.decodeFromString(ShellApiResponse.serializer(), resp.body())
        if (!dto.ok && dto.error?.code == ErrorCodes.UNSUPPORTED) {
            throw McpProtocolException(
                EmbeddedMcpCoreBackend.ERR_SECURITY_BLOCKED,
                dto.error?.message ?: "安全原則攔截：禁止執行危險指令",
            )
        }
        if (!dto.ok && dto.exitCode == null) {
            throw McpProtocolException(
                EmbeddedMcpCoreBackend.ERR_TOOL_FAILED,
                dto.error?.message ?: "shell 指令執行失敗",
            )
        }
        return buildJsonObject {
            put("exitCode", dto.exitCode ?: -1)
            put("stdout", dto.stdout.orEmpty())
            put("stderr", dto.stderr.orEmpty())
        }
    }

    override suspend fun readLogcat(deviceId: String, filter: String?, lines: Int): JsonElement {
        val limit = lines.coerceIn(1, 5_000)
        val query = buildString {
            append("?lines=").append(limit)
            if (!filter.isNullOrBlank()) {
                append("&filter=").append(URLEncoder.encode(filter, StandardCharsets.UTF_8))
            }
        }
        val resp = sendGet("${baseUrlProvider()}/api/devices/${encodeSegment(deviceId)}/logcat$query")
        ensureSuccess(resp, "讀取 logcat 失敗")
        return json.parseToJsonElement(resp.body())
    }

    override suspend fun dumpUiHierarchy(deviceId: String, format: String): JsonElement {
        val normalized = format.lowercase()
        if (normalized != "xml" && normalized != "json") {
            throw McpProtocolException(EmbeddedMcpCoreBackend.ERR_INVALID_PARAMS, "format 僅支援 xml 或 json，收到：$format")
        }
        val payload = json.encodeToString(UiHierarchyArgs.serializer(), UiHierarchyArgs(format = normalized))
        val resp = sendPost("${baseUrlProvider()}/api/devices/${encodeSegment(deviceId)}/ui-hierarchy", payload, timeoutMs = 25_000)
        ensureSuccess(resp, "傾印 UI 節點樹失敗")
        return json.parseToJsonElement(resp.body())
    }

    private fun sendGet(url: String, timeoutMs: Int = 15_000): HttpResponse<String> {
        val request = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .header(PcServer.HEADER_TOKEN, tokenProvider())
            .timeout(Duration.ofMillis(timeoutMs.toLong()))
            .GET()
            .build()
        return executeOrThrow(request)
    }

    private fun sendPost(url: String, jsonBody: String, timeoutMs: Int = 30_000): HttpResponse<String> {
        val request = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .header(PcServer.HEADER_TOKEN, tokenProvider())
            .header("Content-Type", "application/json")
            .timeout(Duration.ofMillis(timeoutMs.toLong()))
            .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
            .build()
        return executeOrThrow(request)
    }

    private fun executeOrThrow(request: HttpRequest): HttpResponse<String> = try {
        httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    } catch (e: ConnectException) {
        throw McpProtocolException(
            EmbeddedMcpCoreBackend.ERR_TOOL_FAILED,
            "無法連線至幻控桌面伺服器（${request.uri().host}:${request.uri().port}），請先啟動桌面戰情室。",
        )
    } catch (e: Exception) {
        if (e.cause is ConnectException) {
            throw McpProtocolException(
                EmbeddedMcpCoreBackend.ERR_TOOL_FAILED,
                "無法連線至幻控桌面伺服器（${request.uri().host}:${request.uri().port}），請先啟動桌面戰情室。",
            )
        }
        throw McpProtocolException(
            EmbeddedMcpCoreBackend.ERR_TOOL_FAILED,
            "本機閘道請求失敗：${e.message ?: e::class.simpleName}",
        )
    }

    private fun ensureSuccess(resp: HttpResponse<String>, prefix: String) {
        if (resp.statusCode() != 200) {
            throw McpProtocolException(
                EmbeddedMcpCoreBackend.ERR_TOOL_FAILED,
                "$prefix（HTTP ${resp.statusCode()}）：${resp.body()}",
            )
        }
    }

    private fun encodeSegment(raw: String): String =
        URLEncoder.encode(raw, StandardCharsets.UTF_8)
}
