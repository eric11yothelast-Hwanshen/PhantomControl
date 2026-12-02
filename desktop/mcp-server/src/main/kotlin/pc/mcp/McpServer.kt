package pc.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.BufferedWriter

/**
 * 幻控 PhantomControl MCP Server（stdio JSON-RPC 2.0，相容 MCP 2025-11-25 子集）：
 * 支援 `initialize`、`notifications/initialized`、`ping`、`tools/list`、`tools/call`、`shutdown`。
 *
 * 所有工具執行皆委派至 [McpCoreBackend]（`desktop:core` 薄殼）。
 */
class McpServer(
    private val backend: McpCoreBackend,
    private val serverVersion: String = SERVER_VERSION,
    private val logger: (String) -> Unit = { System.err.println("[MCP] $it") },
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    var shutdownRequested: Boolean = false
        private set

    /**
     * 執行 stdio 主迴圈，逐行讀取 JSON-RPC 請求並將回應寫入 [output]。
     */
    suspend fun runStdio(input: BufferedReader, output: BufferedWriter) {
        while (!shutdownRequested) {
            val line = input.readLine() ?: break
            if (line.isBlank()) continue
            val response = handleRawLine(line)
            if (response != null) {
                output.write(response)
                output.newLine()
                output.flush()
            }
        }
    }

    /**
     * 處理單行 JSON-RPC 訊息；若為通知（無 id）則回傳 `null`（依規範不輸出回應）。
     */
    suspend fun handleRawLine(rawLine: String): String? {
        val parsed = runCatching { json.parseToJsonElement(rawLine).jsonObject }.getOrElse { e ->
            logger("解析 JSON 失敗：${e.message}")
            return encodeError(JsonNull, ERR_PARSE_ERROR, "JSON 解析錯誤：${e.message}")
        }

        val id: JsonElement? = parsed["id"]
        val method = parsed["method"]?.jsonPrimitive?.contentOrNull
        if (method.isNullOrBlank()) {
            return if (id != null) {
                encodeError(id, ERR_INVALID_REQUEST, "缺少必要欄位：method")
            } else {
                null
            }
        }

        // 通知訊息（無 id）：依 JSON-RPC 2.0 規範不回覆，未知通知靜默忽略
        if (id == null) {
            if (method == "notifications/initialized" || method == "initialized") {
                logger("MCP client 已完成初始化握手")
            } else {
                logger("忽略通知：$method")
            }
            return null
        }

        val params = parsed["params"] as? JsonObject ?: buildJsonObject {}

        return try {
            val result: JsonObject = when (method) {
                "initialize" -> handleInitialize()
                "ping" -> buildJsonObject {}
                "tools/list" -> McpToolRegistry.asJsonObject()
                "tools/call" -> handleToolsCall(params)
                "shutdown" -> {
                    shutdownRequested = true
                    buildJsonObject {}
                }
                else -> throw McpProtocolException(ERR_METHOD_NOT_FOUND, "不支援的方法：$method")
            }
            encodeResult(id, result)
        } catch (e: McpProtocolException) {
            encodeError(id, e.code, e.message)
        } catch (e: Exception) {
            logger("處理 $method 發生未預期錯誤：${e.message}")
            encodeError(id, ERR_INTERNAL_ERROR, e.message ?: "內部錯誤")
        }
    }

    private fun handleInitialize(): JsonObject = buildJsonObject {
        put("protocolVersion", PROTOCOL_VERSION)
        put(
            "capabilities",
            buildJsonObject {
                put("tools", buildJsonObject {})
            },
        )
        put(
            "serverInfo",
            buildJsonObject {
                put("name", SERVER_NAME)
                put("version", serverVersion)
            },
        )
    }

    private suspend fun handleToolsCall(params: JsonObject): JsonObject {
        val toolName = params["name"]?.jsonPrimitive?.contentOrNull
            ?: throw McpProtocolException(ERR_INVALID_PARAMS, "tools/call 缺少工具名稱 name")
        val arguments = params["arguments"] as? JsonObject ?: buildJsonObject {}

        val payload: JsonElement = when (toolName) {
            McpToolRegistry.TOOL_LIST_DEVICES -> backend.listDevices()

            McpToolRegistry.TOOL_GET_DEVICE_TELEMETRY -> {
                val deviceId = requireString(arguments, "deviceId")
                val windowSeconds = arguments["windowSeconds"]?.jsonPrimitive?.intOrNull ?: 0
                backend.getDeviceTelemetry(deviceId, windowSeconds)
            }

            McpToolRegistry.TOOL_INSTALL_APK -> {
                val deviceId = requireString(arguments, "deviceId")
                val apkPath = requireString(arguments, "apkPath")
                val grantPermissions = arguments["grantPermissions"]?.jsonPrimitive?.booleanOrNull ?: true
                val launchActivity = arguments["launchActivity"]?.jsonPrimitive?.contentOrNull
                backend.installApk(deviceId, apkPath, grantPermissions, launchActivity)
            }

            McpToolRegistry.TOOL_EXEC_SHIZUKU_SHELL -> {
                val deviceId = requireString(arguments, "deviceId")
                val command = requireString(arguments, "command")
                val timeoutMs = arguments["timeoutMs"]?.jsonPrimitive?.intOrNull ?: 15_000
                backend.execShizukuShell(deviceId, command, timeoutMs)
            }

            McpToolRegistry.TOOL_READ_LOGCAT -> {
                val deviceId = requireString(arguments, "deviceId")
                val filter = arguments["filter"]?.jsonPrimitive?.contentOrNull
                val lines = arguments["lines"]?.jsonPrimitive?.intOrNull ?: 200
                backend.readLogcat(deviceId, filter, lines)
            }

            McpToolRegistry.TOOL_DUMP_UI_HIERARCHY -> {
                val deviceId = requireString(arguments, "deviceId")
                val format = arguments["format"]?.jsonPrimitive?.contentOrNull ?: "xml"
                backend.dumpUiHierarchy(deviceId, format)
            }

            else -> throw McpProtocolException(ERR_METHOD_NOT_FOUND, "未知的 MCP 工具：$toolName")
        }

        val text = json.encodeToString(JsonElement.serializer(), payload)
        return buildJsonObject {
            put(
                "content",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("type", "text")
                            put("text", text)
                        },
                    )
                },
            )
            put("isError", false)
        }
    }

    private fun requireString(obj: JsonObject, key: String): String {
        val value = obj[key]?.jsonPrimitive?.contentOrNull
        if (value.isNullOrBlank()) {
            throw McpProtocolException(ERR_INVALID_PARAMS, "缺少必要參數：$key")
        }
        return value
    }

    private fun encodeResult(id: JsonElement, result: JsonObject): String {
        val response = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }
        return json.encodeToString(JsonObject.serializer(), response)
    }

    private fun encodeError(id: JsonElement, code: Int, message: String): String {
        val response = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put(
                "error",
                buildJsonObject {
                    put("code", code)
                    put("message", message)
                },
            )
        }
        return json.encodeToString(JsonObject.serializer(), response)
    }

    companion object {
        const val SERVER_NAME: String = "phantomcontrol"
        const val SERVER_VERSION: String = "0.3.0"
        const val PROTOCOL_VERSION: String = "2025-11-25"

        const val ERR_PARSE_ERROR: Int = -32700
        const val ERR_INVALID_REQUEST: Int = -32600
        const val ERR_METHOD_NOT_FOUND: Int = -32601
        const val ERR_INVALID_PARAMS: Int = -32602
        const val ERR_INTERNAL_ERROR: Int = -32603
    }
}
