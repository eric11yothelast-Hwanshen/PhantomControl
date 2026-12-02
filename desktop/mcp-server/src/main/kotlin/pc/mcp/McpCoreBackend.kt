package pc.mcp

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import pc.core.ApkUploadSession
import pc.core.CommandRouter
import pc.core.DeviceManager
import pc.core.DeviceSnapshot
import pc.core.DeviceStatus
import pc.core.LogcatBuffer
import pc.core.LogcatService
import pc.core.TelemetryStore
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.EventLogcat
import pc.shared.protocol.TelemetryFrame
import pc.shared.protocol.UiHierarchyArgs
import pc.shared.protocol.UiHierarchyResult
import java.io.File

/**
 * MCP 協議層錯誤（對應 JSON-RPC error code 與訊息）。
 */
class McpProtocolException(
    val code: Int,
    override val message: String,
) : RuntimeException(message)

/**
 * MCP 工具薄殼後端介面（所有實作一律委派至 `desktop:core` 既有服務）。
 */
interface McpCoreBackend {
    suspend fun listDevices(): JsonElement
    suspend fun getDeviceTelemetry(deviceId: String, windowSeconds: Int): JsonElement
    suspend fun installApk(
        deviceId: String,
        apkPath: String,
        grantPermissions: Boolean,
        launchActivity: String?,
    ): JsonElement
    suspend fun execShizukuShell(deviceId: String, command: String, timeoutMs: Int): JsonElement
    suspend fun readLogcat(deviceId: String, filter: String?, lines: Int): JsonElement
    suspend fun dumpUiHierarchy(deviceId: String, format: String): JsonElement
}

/**
 * 內嵌式 `desktop:core` 薄殼後端：
 * 六個 MCP 工具皆直接呼叫 [DeviceManager]、[TelemetryStore]、[ApkUploadSession]、[CommandRouter]、[LogcatService]，
 * 不另闢系統互動路徑，確保 `DangerousCommandFilter` 與協議校驗全數生效。
 */
class EmbeddedMcpCoreBackend(
    private val deviceManager: DeviceManager,
    private val commandRouter: CommandRouter,
    private val telemetryStore: TelemetryStore,
    private val logcatService: LogcatService,
    private val apkUploadSession: ApkUploadSession,
    private val logcatTempCollectDelayMs: Long = DEFAULT_LOGCAT_COLLECT_DELAY_MS,
) : McpCoreBackend {

    private val logcatBuffer: LogcatBuffer get() = logcatService.buffer

    override suspend fun listDevices(): JsonElement {
        val devices = deviceManager.listDevices()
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
                            buildJsonArray {
                                d.capabilities.forEach { add(JsonPrimitive(it)) }
                            },
                        )
                        put("lastSeenTs", d.lastPongMs)
                    },
                )
            }
        }
    }

    override suspend fun getDeviceTelemetry(deviceId: String, windowSeconds: Int): JsonElement {
        requireOnlineDevice(deviceId)
        if (windowSeconds < 0) {
            throw McpProtocolException(ERR_INVALID_PARAMS, "windowSeconds 不得為負數：$windowSeconds")
        }
        val history = telemetryStore.getHistory(deviceId)
            ?: throw McpProtocolException(ERR_TOOL_FAILED, "裝置 $deviceId 尚無遙測資料")

        return if (windowSeconds == 0) {
            val latest = history.latest
                ?: throw McpProtocolException(ERR_TOOL_FAILED, "裝置 $deviceId 尚無最新遙測幀")
            telemetryFrameToJson(latest)
        } else {
            val frames = history.realtimeFrames
            if (frames.isEmpty()) {
                buildJsonArray {}
            } else {
                val cutoffTs = frames.last().ts - windowSeconds.toLong() * 1_000L
                val window = frames.filter { it.ts >= cutoffTs }
                buildJsonArray {
                    window.forEach { add(telemetryFrameToJson(it)) }
                }
            }
        }
    }

    override suspend fun installApk(
        deviceId: String,
        apkPath: String,
        grantPermissions: Boolean,
        launchActivity: String?,
    ): JsonElement {
        requireOnlineDevice(deviceId)

        val trimmedActivity = launchActivity?.trim()?.takeIf { it.isNotEmpty() }
        if (trimmedActivity != null && !LAUNCH_ACTIVITY_REGEX.matches(trimmedActivity)) {
            throw McpProtocolException(
                ERR_INVALID_PARAMS,
                "launchActivity 格式無效或含不安全字元：$trimmedActivity（僅允許 ^[a-zA-Z0-9._/]+$）",
            )
        }

        val apkFile = File(apkPath)
        val (installRes, parsed) = apkUploadSession.uploadAndInstall(
            deviceId = deviceId,
            apkFile = apkFile,
            grantPermissions = grantPermissions,
        )
        if (!installRes.ok) {
            throw McpProtocolException(
                ERR_TOOL_FAILED,
                installRes.error?.message ?: "APK 安裝失敗（exitCode=${installRes.exitCode}）",
            )
        }

        val launchJson = if (trimmedActivity != null) {
            // 透過 CommandRouter.execShell 啟動指定 Activity（受雙層防護管控）
            val launchRes = commandRouter.execShell(
                deviceId = deviceId,
                command = "am start -n $trimmedActivity",
            )
            buildJsonObject {
                put("activity", trimmedActivity)
                put("ok", launchRes.ok)
                launchRes.exitCode?.let { put("exitCode", it) }
                put("stdout", launchRes.stdout.orEmpty())
                put("stderr", launchRes.stderr.orEmpty())
                launchRes.error?.let { put("error", it.message) }
            }
        } else {
            null
        }

        return buildJsonObject {
            put("ok", true)
            put("session", parsed?.session ?: "installed")
            put("installed", true)
            if (launchJson != null) {
                put("launch", launchJson)
            }
        }
    }

    override suspend fun execShizukuShell(deviceId: String, command: String, timeoutMs: Int): JsonElement {
        requireOnlineDevice(deviceId)
        if (command.isBlank()) {
            throw McpProtocolException(ERR_INVALID_PARAMS, "command 不得為空")
        }
        val effectiveTimeout = timeoutMs.coerceIn(1_000, 120_000)
        // 鐵律②：必須薄殼呼叫 CommandRouter.execShell，確保 DangerousCommandFilter 生效
        val result = commandRouter.execShell(
            deviceId = deviceId,
            command = command,
            timeoutMs = effectiveTimeout,
        )
        if (!result.ok && result.error?.code == ErrorCodes.UNSUPPORTED) {
            throw McpProtocolException(
                ERR_SECURITY_BLOCKED,
                result.error?.message ?: "安全原則攔截：禁止執行危險指令",
            )
        }
        if (!result.ok && result.exitCode == null) {
            throw McpProtocolException(
                ERR_TOOL_FAILED,
                result.error?.message ?: "shell 指令執行失敗",
            )
        }
        return buildJsonObject {
            put("exitCode", result.exitCode ?: -1)
            put("stdout", result.stdout.orEmpty())
            put("stderr", result.stderr.orEmpty())
        }
    }

    override suspend fun readLogcat(deviceId: String, filter: String?, lines: Int): JsonElement {
        requireOnlineDevice(deviceId)
        val limit = lines.coerceIn(1, 5_000)

        var tempSubId: String? = null
        val logs: List<EventLogcat> = try {
            if (!logcatBuffer.hasLogsForDevice(deviceId)) {
                val (subRes, subId) = logcatService.subscribe(deviceId = deviceId, filter = filter)
                if (!subRes.ok || subId == null) {
                    throw McpProtocolException(
                        ERR_TOOL_FAILED,
                        subRes.error?.message ?: "訂閱裝置 logcat 失敗",
                    )
                }
                tempSubId = subId
                if (logcatTempCollectDelayMs > 0) {
                    delay(logcatTempCollectDelayMs)
                }
            }
            logcatBuffer.query(
                deviceId = deviceId,
                keyword = filter,
                limit = limit,
            )
        } finally {
            // 退訂必須觸發 agent 端 kill 進程，避免殘留
            tempSubId?.let { subId ->
                runCatching { logcatService.unsubscribe(deviceId, subId) }
            }
        }

        return buildJsonArray {
            for (evt in logs) {
                add(
                    buildJsonObject {
                        put("subscriptionId", evt.subscriptionId)
                        put("level", evt.level)
                        put("tag", evt.tag)
                        put("line", evt.line)
                        put("ts", evt.ts)
                    },
                )
            }
        }
    }

    override suspend fun dumpUiHierarchy(deviceId: String, format: String): JsonElement {
        requireOnlineDevice(deviceId)
        val normalized = format.lowercase()
        if (normalized != "xml" && normalized != "json") {
            throw McpProtocolException(ERR_INVALID_PARAMS, "format 僅支援 xml 或 json，收到：$format")
        }
        val args = EnvelopeCodec.json.encodeToJsonElement(UiHierarchyArgs(format = normalized)).jsonObject
        val result = commandRouter.dispatch(
            deviceId = deviceId,
            cmd = CommandRegistry.UI_HIERARCHY,
            args = args,
            timeoutMs = 20_000,
        )
        if (!result.ok) {
            throw McpProtocolException(
                ERR_TOOL_FAILED,
                result.error?.message ?: "傾印 UI 節點樹失敗",
            )
        }
        val parsed = result.data?.let {
            runCatching { EnvelopeCodec.json.decodeFromJsonElement<UiHierarchyResult>(it) }.getOrNull()
        }
        return buildJsonObject {
            put("format", parsed?.format ?: normalized)
            parsed?.xml?.let { put("xml", it) }
            parsed?.json?.let { put("json", it) }
        }
    }

    private fun requireOnlineDevice(deviceId: String): DeviceSnapshot {
        val all = deviceManager.listDevices()
        val target = all.firstOrNull { it.deviceId == deviceId }
        if (target == null || target.status != DeviceStatus.ONLINE) {
            val onlineCount = all.count { it.status == DeviceStatus.ONLINE }
            val summary = if (all.isEmpty()) {
                "無已註冊裝置"
            } else {
                all.joinToString(", ") { "${it.deviceId}(${it.status.name})" }
            }
            throw McpProtocolException(
                ERR_DEVICE_OFFLINE,
                "裝置 '$deviceId' 離線或不存在（目前線上裝置數：$onlineCount，裝置清單：[$summary]）",
            )
        }
        return target
    }

    private fun telemetryFrameToJson(frame: TelemetryFrame): JsonObject = buildJsonObject {
        put("deviceId", frame.deviceId)
        put("ts", frame.ts)
        put("cpu", EnvelopeCodec.json.encodeToJsonElement(frame.cpu))
        frame.gpu?.let { put("gpu", EnvelopeCodec.json.encodeToJsonElement(it)) }
        put("battery", EnvelopeCodec.json.encodeToJsonElement(frame.battery))
        put("mem", EnvelopeCodec.json.encodeToJsonElement(frame.mem))
        put("net", EnvelopeCodec.json.encodeToJsonElement(frame.net))
    }

    companion object {
        const val ERR_INVALID_PARAMS: Int = -32602
        const val ERR_DEVICE_OFFLINE: Int = -32001
        const val ERR_SECURITY_BLOCKED: Int = -32002
        const val ERR_TOOL_FAILED: Int = -32003

        const val DEFAULT_LOGCAT_COLLECT_DELAY_MS: Long = 500L
        val LAUNCH_ACTIVITY_REGEX = Regex("^[a-zA-Z0-9._/]+$")
    }
}
