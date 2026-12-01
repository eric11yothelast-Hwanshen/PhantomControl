package pc.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import pc.service.ShellResult
import pc.shared.protocol.AppOpsQueryResult
import pc.shared.protocol.AppOpsSetArgs
import pc.shared.protocol.AppPackageArgs
import pc.shared.protocol.CmdErrorDetail
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.DndResult
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.NetworkSetModeArgs
import pc.shared.protocol.NetworkSetModeResult
import pc.shared.protocol.ProcSnapshotArgs
import pc.shared.protocol.ProcSnapshotResult
import pc.shared.protocol.ShellExecArgs
import java.util.UUID

/**
 * Android Agent 命令執行器：
 * 所有高權限動作一律透過注入的 [execShell]（底層為 AIDL `IPhantomAgentService.exec`）執行，
 * 嚴禁直接呼叫系統指令；所有改動系統狀態的命令在修改前必先快照原值並於還原時恢復。
 */
class AgentCommandExecutor(
    private val execShell: suspend (command: String, timeoutMs: Int) -> ShellResult,
    private val detectCellularGen: suspend () -> String = { "unknown" },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    @Volatile
    private var preferredNetworkSnapshot: String? = null

    @Volatile
    private var dndModeSnapshot: String? = null

    suspend fun execute(request: CmdRequest, deviceId: String): CmdResult = when (request.cmd) {
        CommandRegistry.SHELL_EXEC -> handleShellExec(request, deviceId)
        CommandRegistry.NETWORK_SET_MODE -> handleNetworkSetMode(request, deviceId)
        CommandRegistry.DND_ENABLE -> handleDndEnable(request, deviceId)
        CommandRegistry.DND_DISABLE -> handleDndDisable(request, deviceId)
        CommandRegistry.APP_FREEZE -> handleAppFreeze(request, deviceId, freeze = true)
        CommandRegistry.APP_UNFREEZE -> handleAppFreeze(request, deviceId, freeze = false)
        CommandRegistry.PROC_SNAPSHOT -> handleProcSnapshot(request, deviceId)
        CommandRegistry.APP_FORCE_STOP -> handleAppForceStop(request, deviceId)
        CommandRegistry.APPOPS_QUERY -> handleAppOpsQuery(request, deviceId)
        CommandRegistry.APPOPS_SET -> handleAppOpsSet(request, deviceId)
        else -> errorResult(
            request = request,
            deviceId = deviceId,
            code = ErrorCodes.CAPABILITY_MISSING,
            message = "裝置不支援命令：${request.cmd}",
        )
    }

    private suspend fun handleShellExec(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<ShellExecArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "shell.exec 參數格式錯誤：${e.message}")
        }

        if (AgentCommandGuard.isBlocked(args.command)) {
            return errorResult(request, deviceId, ErrorCodes.UNSUPPORTED, "安全原則攔截：禁止執行危險指令")
        }

        val timeoutMs = args.timeoutMs ?: request.timeoutMs
        val shellResult = execShell(args.command, timeoutMs)
        return shellToCmdResult(request, deviceId, shellResult)
    }

    private suspend fun handleNetworkSetMode(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<NetworkSetModeArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "network.setMode 參數格式錯誤：${e.message}")
        }

        return when (args.preferred.lowercase()) {
            "4g" -> {
                val current = execShell("settings get global preferred_network_mode", request.timeoutMs)
                    .stdout.trim().takeIf { it.isNotBlank() && it != "null" }
                if (preferredNetworkSnapshot == null && current != null) {
                    preferredNetworkSnapshot = current
                }
                val putRes = execShell("settings put global preferred_network_mode $LTE_ONLY_MODE", request.timeoutMs)
                val readBack = execShell("settings get global preferred_network_mode", request.timeoutMs).stdout.trim()
                val actualGen = detectCellularGen()
                val applied = putRes.exitCode == 0 && readBack == LTE_ONLY_MODE && actualGen != "5g"
                val data = EnvelopeCodec.json.encodeToJsonElement(
                    NetworkSetModeResult(
                        applied = applied,
                        actualGen = actualGen,
                        snapshotValue = preferredNetworkSnapshot,
                    ),
                ).jsonObject
                okResult(
                    request = request,
                    deviceId = deviceId,
                    exitCode = putRes.exitCode,
                    stdout = putRes.stdout,
                    stderr = putRes.stderr,
                    data = data,
                )
            }

            "auto" -> {
                val snapshot = preferredNetworkSnapshot
                val putRes = if (!snapshot.isNullOrBlank()) {
                    execShell("settings put global preferred_network_mode $snapshot", request.timeoutMs)
                } else {
                    ShellResult(exitCode = 0, stdout = "", stderr = "", timedOut = false)
                }
                preferredNetworkSnapshot = null
                val actualGen = detectCellularGen()
                val data = EnvelopeCodec.json.encodeToJsonElement(
                    NetworkSetModeResult(
                        applied = putRes.exitCode == 0,
                        actualGen = actualGen,
                        snapshotValue = snapshot,
                    ),
                ).jsonObject
                okResult(
                    request = request,
                    deviceId = deviceId,
                    exitCode = putRes.exitCode,
                    stdout = putRes.stdout,
                    stderr = putRes.stderr,
                    data = data,
                )
            }

            else -> errorResult(
                request,
                deviceId,
                ErrorCodes.PROTOCOL_VIOLATION,
                "network.setMode 僅支援 4g 或 auto，收到：${args.preferred}",
            )
        }
    }

    private suspend fun handleDndEnable(request: CmdRequest, deviceId: String): CmdResult {
        val current = execShell("settings get global zen_mode", request.timeoutMs)
            .stdout.trim().takeIf { it.isNotBlank() && it != "null" }
        if (dndModeSnapshot == null) {
            dndModeSnapshot = current ?: "0"
        }
        val res = execShell("cmd notification set_dnd on", request.timeoutMs)
        val data = EnvelopeCodec.json.encodeToJsonElement(
            DndResult(previousMode = dndModeSnapshot),
        ).jsonObject
        return if (res.exitCode == 0) {
            okResult(request, deviceId, res.exitCode, res.stdout, res.stderr, data)
        } else {
            shellToCmdResult(request, deviceId, res)
        }
    }

    private suspend fun handleDndDisable(request: CmdRequest, deviceId: String): CmdResult {
        val snapshot = dndModeSnapshot
        dndModeSnapshot = null
        val cmd = if (snapshot == null || snapshot == "0") {
            "cmd notification set_dnd off"
        } else {
            "settings put global zen_mode $snapshot"
        }
        val res = execShell(cmd, request.timeoutMs)
        val data = EnvelopeCodec.json.encodeToJsonElement(
            DndResult(previousMode = snapshot),
        ).jsonObject
        return if (res.exitCode == 0) {
            okResult(request, deviceId, res.exitCode, res.stdout, res.stderr, data)
        } else {
            shellToCmdResult(request, deviceId, res)
        }
    }

    private suspend fun handleAppFreeze(
        request: CmdRequest,
        deviceId: String,
        freeze: Boolean,
    ): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<AppPackageArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "${request.cmd} 參數格式錯誤：${e.message}")
        }
        if (!PACKAGE_NAME_REGEX.matches(args.packageName)) {
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "無效的套件名稱：${args.packageName}")
        }
        val action = if (freeze) "suspend" else "unsuspend"
        val res = execShell("pm $action --user 0 ${args.packageName}", request.timeoutMs)
        return if (res.exitCode == 0) {
            okResult(request, deviceId, res.exitCode, res.stdout, res.stderr, buildJsonObject {})
        } else {
            shellToCmdResult(request, deviceId, res)
        }
    }

    private suspend fun handleProcSnapshot(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            if (request.args.isEmpty()) ProcSnapshotArgs() else EnvelopeCodec.json.decodeFromJsonElement<ProcSnapshotArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "proc.snapshot 參數格式錯誤：${e.message}")
        }
        val res = execShell("dumpsys meminfo --checkin", request.timeoutMs)
        if (res.exitCode != 0) {
            return shellToCmdResult(request, deviceId, res)
        }
        val processes = ProcessAndAppOpsParsers.parseMeminfoCheckin(res.stdout)
        val data = EnvelopeCodec.json.encodeToJsonElement(
            ProcSnapshotResult(scope = args.scope, processes = processes),
        ).jsonObject
        return okResult(request, deviceId, res.exitCode, res.stdout, res.stderr, data)
    }

    private suspend fun handleAppForceStop(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<AppPackageArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "app.forceStop 參數格式錯誤：${e.message}")
        }
        if (!PACKAGE_NAME_REGEX.matches(args.packageName)) {
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "無效的套件名稱：${args.packageName}")
        }
        val res = execShell("am force-stop ${args.packageName}", request.timeoutMs)
        return if (res.exitCode == 0) {
            okResult(request, deviceId, res.exitCode, res.stdout, res.stderr, buildJsonObject {})
        } else {
            shellToCmdResult(request, deviceId, res)
        }
    }

    private suspend fun handleAppOpsQuery(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<AppPackageArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "appops.query 參數格式錯誤：${e.message}")
        }
        if (!PACKAGE_NAME_REGEX.matches(args.packageName)) {
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "無效的套件名稱：${args.packageName}")
        }
        val res = execShell("appops get ${args.packageName}", request.timeoutMs)
        if (res.exitCode != 0) {
            return shellToCmdResult(request, deviceId, res)
        }
        val ops = ProcessAndAppOpsParsers.parseAppOpsGet(res.stdout)
        val data = EnvelopeCodec.json.encodeToJsonElement(
            AppOpsQueryResult(packageName = args.packageName, ops = ops),
        ).jsonObject
        return okResult(request, deviceId, res.exitCode, res.stdout, res.stderr, data)
    }

    private suspend fun handleAppOpsSet(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<AppOpsSetArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "appops.set 參數格式錯誤：${e.message}")
        }
        if (!PACKAGE_NAME_REGEX.matches(args.packageName)) {
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "無效的套件名稱：${args.packageName}")
        }
        if (!APPOP_NAME_REGEX.matches(args.op)) {
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "無效的 AppOp 名稱：${args.op}")
        }
        val mode = args.mode.lowercase()
        if (mode !in ALLOWED_APPOP_MODES) {
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "不支援的 AppOp 模式：${args.mode}")
        }
        val res = execShell("appops set ${args.packageName} ${args.op} $mode", request.timeoutMs)
        return if (res.exitCode == 0) {
            okResult(request, deviceId, res.exitCode, res.stdout, res.stderr, buildJsonObject {})
        } else {
            shellToCmdResult(request, deviceId, res)
        }
    }

    private fun shellToCmdResult(request: CmdRequest, deviceId: String, shellResult: ShellResult): CmdResult {
        if (shellResult.timedOut) {
            return CmdResult(
                msgId = idGenerator(),
                replyTo = request.msgId,
                deviceId = deviceId,
                ts = clockMs(),
                cmd = request.cmd,
                ok = false,
                exitCode = shellResult.exitCode,
                stdout = shellResult.stdout,
                stderr = shellResult.stderr,
                data = buildJsonObject {
                    put("exitCode", shellResult.exitCode)
                    put("stdout", shellResult.stdout)
                    put("stderr", shellResult.stderr)
                },
                error = CmdErrorDetail(
                    code = ErrorCodes.COMMAND_TIMEOUT,
                    message = shellResult.stderr.ifBlank { "指令執行逾時" },
                ),
            )
        }

        val ok = shellResult.exitCode == 0
        return CmdResult(
            msgId = idGenerator(),
            replyTo = request.msgId,
            deviceId = deviceId,
            ts = clockMs(),
            cmd = request.cmd,
            ok = ok,
            exitCode = shellResult.exitCode,
            stdout = shellResult.stdout,
            stderr = shellResult.stderr,
            data = buildJsonObject {
                put("exitCode", shellResult.exitCode)
                put("stdout", shellResult.stdout)
                put("stderr", shellResult.stderr)
            },
            error = if (ok) {
                null
            } else {
                CmdErrorDetail(
                    code = ErrorCodes.SHELL_FAILED,
                    message = "shell 結束碼非零：${shellResult.exitCode}",
                )
            },
        )
    }

    private fun okResult(
        request: CmdRequest,
        deviceId: String,
        exitCode: Int = 0,
        stdout: String = "",
        stderr: String = "",
        data: JsonObject = buildJsonObject {},
    ): CmdResult = CmdResult(
        msgId = idGenerator(),
        replyTo = request.msgId,
        deviceId = deviceId,
        ts = clockMs(),
        cmd = request.cmd,
        ok = true,
        exitCode = exitCode,
        stdout = stdout,
        stderr = stderr,
        data = data,
    )

    private fun errorResult(
        request: CmdRequest,
        deviceId: String,
        code: String,
        message: String,
    ): CmdResult = CmdResult(
        msgId = idGenerator(),
        replyTo = request.msgId,
        deviceId = deviceId,
        ts = clockMs(),
        cmd = request.cmd,
        ok = false,
        error = CmdErrorDetail(code = code, message = message),
    )

    companion object {
        const val LTE_ONLY_MODE: String = "11"
        private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9._]+$")
        private val APPOP_NAME_REGEX = Regex("^[A-Z0-9_]+$")
        private val ALLOWED_APPOP_MODES = setOf("allow", "ignore", "deny", "default", "foreground")
    }
}
