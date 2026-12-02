package pc.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import pc.shared.protocol.CmdErrorDetail
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.ShellExecArgs
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 命令路由器：負責將命令派發至指定上線裝置，以 `msgId` / `replyTo` 配對結果並處理逾時與遲到的孤兒回應。
 */
class CommandRouter(
    private val deviceManager: DeviceManager,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val logger: (String) -> Unit = { System.err.println("[CommandRouter] $it") },
    val dangerousCommandFilter: DangerousCommandFilter = DangerousCommandFilter(logger = logger),
) {
    private val pending = ConcurrentHashMap<String, CompletableDeferred<CmdResult>>()
    private val orphanCounter = AtomicLong(0)

    /** 累計丟棄的孤兒回應數（供監控與測試驗證） */
    val orphanCount: Long
        get() = orphanCounter.get()

    /** 目前等待中的命令數 */
    val pendingCount: Int
        get() = pending.size

    /**
     * 派發命令至指定裝置並等待結果。
     */
    suspend fun dispatch(
        deviceId: String,
        cmd: String,
        args: JsonObject = buildJsonObject {},
        timeoutMs: Int = CommandRegistry.DEFAULT_TIMEOUT_MS,
    ): CmdResult {
        val msgId = idGenerator()

        if (!CommandRegistry.isRegistered(cmd)) {
            return CmdResult(
                msgId = idGenerator(),
                replyTo = msgId,
                deviceId = deviceId,
                ts = clockMs(),
                cmd = cmd,
                ok = false,
                error = CmdErrorDetail(
                    code = ErrorCodes.CAPABILITY_MISSING,
                    message = "未註冊的命令：$cmd",
                ),
            )
        }

        if (cmd == CommandRegistry.SHELL_EXEC) {
            val rawCommand = args["command"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val decision = dangerousCommandFilter.check(rawCommand)
            if (!decision.allowed) {
                return CmdResult(
                    msgId = idGenerator(),
                    replyTo = msgId,
                    deviceId = deviceId,
                    ts = clockMs(),
                    cmd = cmd,
                    ok = false,
                    error = CmdErrorDetail(
                        code = ErrorCodes.UNSUPPORTED,
                        message = decision.reason ?: "安全原則攔截：禁止執行危險指令",
                    ),
                )
            }
        }

        val session = deviceManager.getSession(deviceId)
        if (session == null || session.status != DeviceStatus.ONLINE) {
            return CmdResult(
                msgId = idGenerator(),
                replyTo = msgId,
                deviceId = deviceId,
                ts = clockMs(),
                cmd = cmd,
                ok = false,
                error = CmdErrorDetail(
                    code = ErrorCodes.CAPABILITY_MISSING,
                    message = "裝置離線或未連線：$deviceId",
                ),
            )
        }

        val deferred = CompletableDeferred<CmdResult>()
        pending[msgId] = deferred

        val request = CmdRequest(
            msgId = msgId,
            deviceId = deviceId,
            ts = clockMs(),
            cmd = cmd,
            args = args,
            timeoutMs = timeoutMs,
        )

        try {
            session.sendText(EnvelopeCodec.encode(request))
        } catch (e: Exception) {
            pending.remove(msgId)
            return CmdResult(
                msgId = idGenerator(),
                replyTo = msgId,
                deviceId = deviceId,
                ts = clockMs(),
                cmd = cmd,
                ok = false,
                error = CmdErrorDetail(
                    code = ErrorCodes.SHELL_FAILED,
                    message = "傳送命令至裝置失敗：${e.message}",
                ),
            )
        }

        val result = withTimeoutOrNull(timeoutMs.toLong().coerceAtLeast(1L)) {
            deferred.await()
        }

        if (result == null) {
            pending.remove(msgId)
            return CmdResult(
                msgId = idGenerator(),
                replyTo = msgId,
                deviceId = deviceId,
                ts = clockMs(),
                cmd = cmd,
                ok = false,
                error = CmdErrorDetail(
                    code = ErrorCodes.COMMAND_TIMEOUT,
                    message = "命令執行逾時（超過 ${timeoutMs}ms）",
                ),
            )
        }

        return result
    }

    /**
     * 便利方法：透過 `shell.exec` 在指定裝置執行 shell 指令。
     */
    suspend fun execShell(
        deviceId: String,
        command: String,
        timeoutMs: Int = CommandRegistry.DEFAULT_TIMEOUT_MS,
    ): CmdResult {
        val args = EnvelopeCodec.json.encodeToJsonElement(
            ShellExecArgs(command = command, timeoutMs = timeoutMs),
        ).jsonObject
        return dispatch(
            deviceId = deviceId,
            cmd = CommandRegistry.SHELL_EXEC,
            args = args,
            timeoutMs = timeoutMs,
        )
    }

    /**
     * 接收來自裝置的 `cmd.result`，依 `replyTo` 配對對應等待中的呼叫方；
     * 若無對應 pending 項目（例如逾時後才抵達），丟棄並記錄日誌。
     */
    fun onResult(result: CmdResult): Boolean {
        val deferred = pending.remove(result.replyTo)
        if (deferred == null) {
            orphanCounter.incrementAndGet()
            logger("丟棄遲到的孤兒 cmd.result：replyTo=${result.replyTo}, cmd=${result.cmd}, deviceId=${result.deviceId}")
            return false
        }
        return deferred.complete(result)
    }
}
