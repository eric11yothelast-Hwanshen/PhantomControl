package pc.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import pc.service.ClipboardResult
import pc.service.ShellResult
import pc.shared.protocol.AndroidDataPathGuard
import pc.shared.protocol.ApkInstallArgs
import pc.shared.protocol.ApkInstallResult
import pc.shared.protocol.AppClearCacheResult
import pc.shared.protocol.AppOpsQueryResult
import pc.shared.protocol.AppOpsSetArgs
import pc.shared.protocol.AppPackageArgs
import pc.shared.protocol.ClipboardGetResult
import pc.shared.protocol.ClipboardSetArgs
import pc.shared.protocol.ClipboardSetListenerArgs
import pc.shared.protocol.CmdChunk
import pc.shared.protocol.CmdChunkEnd
import pc.shared.protocol.CmdErrorDetail
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.DisplaySetArgs
import pc.shared.protocol.DisplaySetResult
import pc.shared.protocol.DisplaySnapshot
import pc.shared.protocol.DndResult
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.FilesDeleteArgs
import pc.shared.protocol.FilesDeleteResult
import pc.shared.protocol.FilesGetResult
import pc.shared.protocol.FilesListResult
import pc.shared.protocol.FilesPathArgs
import pc.shared.protocol.FilesPutArgs
import pc.shared.protocol.GrayscaleSetArgs
import pc.shared.protocol.InputKeyArgs
import pc.shared.protocol.KeyMapperBindArgs
import pc.shared.protocol.KeyMapperBindResult
import pc.shared.protocol.LogcatSubscribeArgs
import pc.shared.protocol.LogcatSubscribeResult
import pc.shared.protocol.LogcatUnsubscribeArgs
import pc.shared.protocol.NetworkSetModeArgs
import pc.shared.protocol.NetworkSetModeResult
import pc.shared.protocol.PcMessage
import pc.shared.protocol.ProcSnapshotArgs
import pc.shared.protocol.ProcSnapshotResult
import pc.shared.protocol.SafeKeyCodes
import pc.shared.protocol.ShellExecArgs
import pc.shared.protocol.UiHierarchyArgs
import pc.shared.protocol.UiHierarchyResult
import pc.shared.protocol.UiHierarchyXmlParser
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/**
 * 剪貼簿 AIDL 橋接介面（便於單元測試以 fake binder 驗證）。
 */
interface AgentClipboardBridge {
    fun setClipboard(text: String): ClipboardResult
    fun getClipboard(): ClipboardResult
    fun setListenerEnabled(enabled: Boolean): Boolean
}

/**
 * Android Agent 命令執行器：
 * 所有高權限動作一律透過注入的 [execShell]（底層為 AIDL `IPhantomAgentService.exec`）執行，
 * 嚴禁直接呼叫系統指令；所有改動系統狀態的命令在修改前必先快照原值並於還原時恢復。
 */
class AgentCommandExecutor(
    private val execShell: suspend (command: String, timeoutMs: Int) -> ShellResult,
    private val detectCellularGen: suspend () -> String = { "unknown" },
    private val streamAssembler: StreamAssembler? = null,
    private val logcatSessionManager: LogcatSessionManager? = null,
    private val clipboardBridge: AgentClipboardBridge? = null,
    private val grayscaleController: GrayscaleController = GrayscaleController(execShell),
    private val sendFrame: suspend (PcMessage) -> Unit = {},
    private val resolveCanonicalPath: (String) -> String = { path ->
        runCatching { File(path).canonicalPath }.getOrDefault(path)
    },
    private val logger: (String) -> Unit = { System.err.println("[AgentCommandExecutor] $it") },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    @Volatile
    private var preferredNetworkSnapshot: String? = null

    @Volatile
    private var dndModeSnapshot: String? = null

    @Volatile
    private var displaySnapshot: DisplaySnapshot? = null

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
        CommandRegistry.APK_INSTALL -> handleApkInstall(request, deviceId)
        CommandRegistry.APP_CLEAR_CACHE -> handleAppClearCache(request, deviceId)
        CommandRegistry.DISPLAY_SET -> handleDisplaySet(request, deviceId)
        CommandRegistry.LOGCAT_SUBSCRIBE -> handleLogcatSubscribe(request, deviceId)
        CommandRegistry.LOGCAT_UNSUBSCRIBE -> handleLogcatUnsubscribe(request, deviceId)
        CommandRegistry.CLIPBOARD_SET -> handleClipboardSet(request, deviceId)
        CommandRegistry.CLIPBOARD_GET -> handleClipboardGet(request, deviceId)
        CommandRegistry.CLIPBOARD_SET_LISTENER -> handleClipboardSetListener(request, deviceId)
        CommandRegistry.GRAYSCALE_SET -> handleGrayscaleSet(request, deviceId)
        CommandRegistry.UI_HIERARCHY -> handleUiHierarchy(request, deviceId)
        CommandRegistry.FILES_LIST -> handleFilesList(request, deviceId)
        CommandRegistry.FILES_GET -> handleFilesGet(request, deviceId)
        CommandRegistry.FILES_PUT -> handleFilesPut(request, deviceId)
        CommandRegistry.FILES_DELETE -> handleFilesDelete(request, deviceId)
        CommandRegistry.KEYMAPPER_BIND -> handleKeyMapperBind(request, deviceId)
        CommandRegistry.INPUT_KEY -> handleInputKey(request, deviceId)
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
        if (args.scope.equals("power", ignoreCase = true)) {
            // 鐵律①：一律經 AIDL execShell 執行 dumpsys power / batterystats
            val powerRes = execShell("dumpsys power", request.timeoutMs)
            if (powerRes.exitCode != 0) {
                return shellToCmdResult(request, deviceId, powerRes)
            }
            val batteryStatsOut = if (args.includeBatteryStats) {
                val bsRes = execShell("dumpsys batterystats --charged", request.timeoutMs.coerceAtLeast(30_000))
                if (bsRes.exitCode == 0) bsRes.stdout else null
            } else {
                null
            }
            val parsed = WakelockParser.parse(powerRes.stdout, batteryStatsOut)
            val data = EnvelopeCodec.json.encodeToJsonElement(parsed).jsonObject
            return okResult(request, deviceId, powerRes.exitCode, powerRes.stdout, powerRes.stderr, data)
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

    private suspend fun handleApkInstall(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<ApkInstallArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "apk.install 參數格式錯誤：${e.message}")
        }

        val assembler = streamAssembler
            ?: return errorResult(request, deviceId, ErrorCodes.CAPABILITY_MISSING, "未初始化分塊重組器")

        val assembly = assembler.consumeResult(args.streamId)
        if (assembly == null || !assembly.ready || assembly.file == null) {
            return errorResult(
                request = request,
                deviceId = deviceId,
                code = ErrorCodes.PROTOCOL_VIOLATION,
                message = assembly?.errorMessage ?: "找不到已校驗完成的 APK 分塊：${args.streamId}",
            )
        }

        val apkFile = assembly.file
        try {
            val installCmd = if (args.grantPermissions) {
                "pm install -r -g -t ${apkFile.absolutePath}"
            } else {
                "pm install -r -t ${apkFile.absolutePath}"
            }
            val res = execShell(installCmd, request.timeoutMs.coerceAtLeast(60_000))
            val (installed, sessionOrErr) = StreamAssembler.parsePmInstallOutput(res.stdout, res.stderr, res.exitCode)
            val data = EnvelopeCodec.json.encodeToJsonElement(
                ApkInstallResult(session = sessionOrErr, message = res.stdout.trim()),
            ).jsonObject
            return if (installed) {
                okResult(request, deviceId, res.exitCode, res.stdout, res.stderr, data)
            } else {
                CmdResult(
                    msgId = idGenerator(),
                    replyTo = request.msgId,
                    deviceId = deviceId,
                    ts = clockMs(),
                    cmd = request.cmd,
                    ok = false,
                    exitCode = res.exitCode,
                    stdout = res.stdout,
                    stderr = res.stderr,
                    data = data,
                    error = CmdErrorDetail(
                        code = ErrorCodes.SHELL_FAILED,
                        message = "APK 安裝失敗：$sessionOrErr",
                    ),
                )
            }
        } finally {
            runCatching { apkFile.delete() }
        }
    }

    private suspend fun handleAppClearCache(request: CmdRequest, deviceId: String): CmdResult {
        // 鐵律④：僅允許 pm trim-caches，嚴禁 pm clear
        val res = execShell("pm trim-caches 999G", request.timeoutMs)
        if (res.exitCode != 0) {
            return shellToCmdResult(request, deviceId, res)
        }
        val freedBytes = Regex("""(\d+)\s*bytes""", RegexOption.IGNORE_CASE)
            .find(res.stdout)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val data = EnvelopeCodec.json.encodeToJsonElement(
            AppClearCacheResult(
                freedBytes = freedBytes,
                note = "已執行 pm trim-caches 999G（系統限制僅能全域釋放快取）",
            ),
        ).jsonObject
        return okResult(request, deviceId, res.exitCode, res.stdout, res.stderr, data)
    }

    private suspend fun handleDisplaySet(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<DisplaySetArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "display.set 參數格式錯誤：${e.message}")
        }

        if (args.restore) {
            val snap = displaySnapshot
            if (snap == null) {
                return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "尚無可還原的顯示設定快照")
            }
            snap.size?.takeIf { WM_SIZE_REGEX.matches(it) }?.let { prevSize ->
                val r = execShell("wm size $prevSize", request.timeoutMs)
                if (r.exitCode != 0) return shellToCmdResult(request, deviceId, r)
            }
            snap.density?.takeIf { it in 72..1200 }?.let { prevDensity ->
                val r = execShell("wm density $prevDensity", request.timeoutMs)
                if (r.exitCode != 0) return shellToCmdResult(request, deviceId, r)
            }
            if (snap.refreshRate != null) {
                execShell("settings put system peak_refresh_rate ${snap.refreshRate}", request.timeoutMs)
            } else {
                execShell("settings delete system peak_refresh_rate", request.timeoutMs)
            }
            displaySnapshot = null
            val data = EnvelopeCodec.json.encodeToJsonElement(
                DisplaySetResult(snapshot = snap),
            ).jsonObject
            return okResult(request, deviceId, data = data)
        }

        if (displaySnapshot == null) {
            val curSize = parseWmValue(execShell("wm size", request.timeoutMs).stdout)
            val curDensity = parseWmValue(execShell("wm density", request.timeoutMs).stdout)?.toIntOrNull()
            val curRate = execShell("settings get system peak_refresh_rate", request.timeoutMs)
                .stdout.trim().toFloatOrNull()
            displaySnapshot = DisplaySnapshot(size = curSize, density = curDensity, refreshRate = curRate)
        }

        args.size?.trim()?.takeIf { it.isNotEmpty() }?.let { size ->
            if (!WM_SIZE_REGEX.matches(size)) {
                return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "無效的解析度格式：$size")
            }
            val r = execShell("wm size $size", request.timeoutMs)
            if (r.exitCode != 0) return shellToCmdResult(request, deviceId, r)
        }

        args.density?.let { density ->
            if (density !in 72..1200) {
                return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "無效的 DPI 範圍：$density")
            }
            val r = execShell("wm density $density", request.timeoutMs)
            if (r.exitCode != 0) return shellToCmdResult(request, deviceId, r)
        }

        args.refreshRate?.let { rate ->
            if (rate < 24f || rate > 240f) {
                return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "無效的更新率範圍：$rate")
            }
            val r = execShell("settings put system peak_refresh_rate $rate", request.timeoutMs)
            if (r.exitCode != 0) return shellToCmdResult(request, deviceId, r)
        }

        val data = EnvelopeCodec.json.encodeToJsonElement(
            DisplaySetResult(snapshot = displaySnapshot ?: DisplaySnapshot()),
        ).jsonObject
        return okResult(request, deviceId, data = data)
    }

    private fun parseWmValue(output: String): String? {
        val lines = output.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val target = lines.lastOrNull { it.contains("Override", ignoreCase = true) }
            ?: lines.lastOrNull { it.contains("Physical", ignoreCase = true) }
            ?: lines.lastOrNull()
            ?: return null
        return target.substringAfter(':', "").trim().takeIf { it.isNotEmpty() }
    }

    private fun handleLogcatSubscribe(request: CmdRequest, deviceId: String): CmdResult {
        val manager = logcatSessionManager
            ?: return errorResult(request, deviceId, ErrorCodes.CAPABILITY_MISSING, "Logcat 管理器尚未初始化")
        val args = runCatching {
            if (request.args.isEmpty()) LogcatSubscribeArgs() else EnvelopeCodec.json.decodeFromJsonElement<LogcatSubscribeArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "logcat.subscribe 參數錯誤：${e.message}")
        }
        val subId = runCatching {
            manager.subscribe(deviceId = deviceId, minLevel = args.level, filter = args.filter)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.CAPABILITY_MISSING, "啟動 Logcat 失敗：${e.message}")
        }
        val data = EnvelopeCodec.json.encodeToJsonElement(
            LogcatSubscribeResult(subscriptionId = subId),
        ).jsonObject
        return okResult(request, deviceId, data = data)
    }

    private fun handleLogcatUnsubscribe(request: CmdRequest, deviceId: String): CmdResult {
        val manager = logcatSessionManager
            ?: return errorResult(request, deviceId, ErrorCodes.CAPABILITY_MISSING, "Logcat 管理器尚未初始化")
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<LogcatUnsubscribeArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "logcat.unsubscribe 參數錯誤：${e.message}")
        }
        manager.unsubscribe(args.subscriptionId)
        return okResult(request, deviceId, data = buildJsonObject {})
    }

    private fun handleClipboardSet(request: CmdRequest, deviceId: String): CmdResult {
        val bridge = clipboardBridge
            ?: return errorResult(request, deviceId, ErrorCodes.CAPABILITY_MISSING, "剪貼簿橋接器尚未初始化")
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<ClipboardSetArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "clipboard.set 參數錯誤：${e.message}")
        }
        val res = bridge.setClipboard(args.text)
        return if (res.ok) {
            okResult(request, deviceId, data = buildJsonObject {})
        } else {
            errorResult(request, deviceId, ErrorCodes.SHELL_FAILED, res.error.ifBlank { "寫入剪貼簿失敗" })
        }
    }

    private fun handleClipboardGet(request: CmdRequest, deviceId: String): CmdResult {
        val bridge = clipboardBridge
            ?: return errorResult(request, deviceId, ErrorCodes.CAPABILITY_MISSING, "剪貼簿橋接器尚未初始化")
        val res = bridge.getClipboard()
        return if (res.ok) {
            val data = EnvelopeCodec.json.encodeToJsonElement(
                ClipboardGetResult(text = res.text),
            ).jsonObject
            okResult(request, deviceId, data = data)
        } else {
            errorResult(request, deviceId, ErrorCodes.SHELL_FAILED, res.error.ifBlank { "讀取剪貼簿失敗" })
        }
    }

    private fun handleClipboardSetListener(request: CmdRequest, deviceId: String): CmdResult {
        val bridge = clipboardBridge
            ?: return errorResult(request, deviceId, ErrorCodes.CAPABILITY_MISSING, "剪貼簿橋接器尚未初始化")
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<ClipboardSetListenerArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "clipboard.setListener 參數錯誤：${e.message}")
        }
        val ok = bridge.setListenerEnabled(args.enabled)
        return if (ok) {
            okResult(request, deviceId, data = buildJsonObject {})
        } else {
            errorResult(request, deviceId, ErrorCodes.SHELL_FAILED, "設定剪貼簿監聽器失敗")
        }
    }

    private suspend fun handleGrayscaleSet(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<GrayscaleSetArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "grayscale.set 參數錯誤：${e.message}")
        }
        val ok = grayscaleController.setGrayscale(
            enabled = args.enabled,
            whitelistPackages = args.whitelist,
            timeoutMs = request.timeoutMs,
        )
        return if (ok) {
            okResult(request, deviceId, data = buildJsonObject {})
        } else {
            errorResult(request, deviceId, ErrorCodes.SHELL_FAILED, "設定灰階模式失敗")
        }
    }

    private suspend fun handleUiHierarchy(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            if (request.args.isEmpty()) {
                UiHierarchyArgs()
            } else {
                EnvelopeCodec.json.decodeFromJsonElement<UiHierarchyArgs>(request.args)
            }
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "ui.hierarchy 參數錯誤：${e.message}")
        }
        val format = args.format.lowercase()
        if (format != "xml" && format != "json") {
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "不支援的格式：${args.format}（僅支援 xml 或 json）")
        }

        // 鐵律①：一律經由 AIDL execShell 執行 uiautomator dump 與 cat
        val dumpRes = execShell("uiautomator dump $UI_DUMP_PATH", request.timeoutMs.coerceAtLeast(15_000))
        if (dumpRes.exitCode != 0) {
            return shellToCmdResult(request, deviceId, dumpRes)
        }
        val catRes = execShell("cat $UI_DUMP_PATH", request.timeoutMs)
        if (catRes.exitCode != 0) {
            return shellToCmdResult(request, deviceId, catRes)
        }
        val xml = catRes.stdout
        val resultModel = if (format == "xml") {
            UiHierarchyResult(format = "xml", xml = xml)
        } else {
            val tree = runCatching { UiHierarchyXmlParser.parseToJson(xml) }.getOrElse { e ->
                return errorResult(request, deviceId, ErrorCodes.SHELL_FAILED, "UI 階層 XML 解析失敗：${e.message}")
            }
            UiHierarchyResult(format = "json", json = tree)
        }
        val data = EnvelopeCodec.json.encodeToJsonElement(resultModel).jsonObject
        return okResult(request, deviceId, catRes.exitCode, catRes.stdout, catRes.stderr, data)
    }

    private fun validateAndroidDataPath(
        rawPath: String,
        forbidRootItself: Boolean = false,
    ): AndroidDataPathGuard.ValidationResult {
        val canonical = runCatching { resolveCanonicalPath(rawPath) }.getOrNull()
        val result = AndroidDataPathGuard.validate(
            rawPath = rawPath,
            canonicalPath = canonical,
            forbidRootItself = forbidRootItself,
        )
        if (!result.allowed) {
            logger("拒絕越界或非法路徑：$rawPath（原因：${result.reason}）")
        }
        return result
    }

    private suspend fun handleFilesList(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<FilesPathArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "files.list 參數錯誤：${e.message}")
        }
        val guard = validateAndroidDataPath(args.path)
        if (!guard.allowed || guard.normalizedPath == null) {
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, guard.reason ?: "路徑不允許")
        }
        val safePath = guard.normalizedPath!!
        val res = execShell("ls -la '$safePath'", request.timeoutMs)
        if (res.exitCode != 0) {
            return shellToCmdResult(request, deviceId, res)
        }
        val entries = FileListParser.parseLsLa(res.stdout)
        val data = EnvelopeCodec.json.encodeToJsonElement(
            FilesListResult(path = safePath, entries = entries),
        ).jsonObject
        return okResult(request, deviceId, res.exitCode, res.stdout, res.stderr, data)
    }

    private suspend fun handleFilesGet(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<FilesPathArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "files.get 參數錯誤：${e.message}")
        }
        val guard = validateAndroidDataPath(args.path, forbidRootItself = true)
        if (!guard.allowed || guard.normalizedPath == null) {
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, guard.reason ?: "路徑不允許")
        }
        val safePath = guard.normalizedPath!!

        val sizeRes = execShell("wc -c < '$safePath'", request.timeoutMs)
        if (sizeRes.exitCode != 0) {
            return shellToCmdResult(request, deviceId, sizeRes)
        }
        val totalBytes = sizeRes.stdout.trim().toLongOrNull()
            ?: return errorResult(request, deviceId, ErrorCodes.SHELL_FAILED, "無法讀取檔案大小：${sizeRes.stdout}")

        val streamId = "dl-${idGenerator()}"
        val digest = MessageDigest.getInstance("SHA-256")
        val decoder = Base64.getDecoder()
        val totalChunks = if (totalBytes == 0L) 0 else ((totalBytes + FILE_CHUNK_SIZE_BYTES - 1) / FILE_CHUNK_SIZE_BYTES).toInt()

        for (seq in 0 until totalChunks) {
            val chunkRes = execShell(
                "dd if='$safePath' bs=$FILE_CHUNK_SIZE_BYTES skip=$seq count=1 2>/dev/null | base64",
                request.timeoutMs.coerceAtLeast(30_000),
            )
            if (chunkRes.exitCode != 0) {
                return shellToCmdResult(request, deviceId, chunkRes)
            }
            val compactB64 = chunkRes.stdout.replace("\n", "").replace("\r", "").trim()
            val bytes = runCatching { decoder.decode(compactB64) }.getOrElse { e ->
                return errorResult(request, deviceId, ErrorCodes.SHELL_FAILED, "分塊 base64 解碼失敗：${e.message}")
            }
            digest.update(bytes)
            sendFrame(
                CmdChunk(
                    msgId = idGenerator(),
                    deviceId = deviceId,
                    ts = clockMs(),
                    streamId = streamId,
                    seq = seq,
                    b64 = compactB64,
                    totalBytes = totalBytes,
                ),
            )
        }

        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        sendFrame(
            CmdChunkEnd(
                msgId = idGenerator(),
                deviceId = deviceId,
                ts = clockMs(),
                streamId = streamId,
                seq = totalChunks,
                b64 = "",
                totalBytes = totalBytes,
                checksum = sha256,
            ),
        )

        val data = EnvelopeCodec.json.encodeToJsonElement(
            FilesGetResult(streamId = streamId, totalBytes = totalBytes, checksum = sha256),
        ).jsonObject
        return okResult(request, deviceId, data = data)
    }

    private suspend fun handleFilesPut(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<FilesPutArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "files.put 參數錯誤：${e.message}")
        }
        val guard = validateAndroidDataPath(args.path, forbidRootItself = true)
        if (!guard.allowed || guard.normalizedPath == null) {
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, guard.reason ?: "路徑不允許")
        }
        val safePath = guard.normalizedPath!!

        val assembler = streamAssembler
            ?: return errorResult(request, deviceId, ErrorCodes.CAPABILITY_MISSING, "未初始化分塊重組器")
        val assembly = assembler.consumeResult(args.streamId)
        if (assembly == null || !assembly.ready || assembly.file == null) {
            return errorResult(
                request = request,
                deviceId = deviceId,
                code = ErrorCodes.PROTOCOL_VIOLATION,
                message = assembly?.errorMessage ?: "找不到已校驗完成的上傳分塊：${args.streamId}",
            )
        }

        val stagedFile = assembly.file
        try {
            val cpRes = execShell("cp '${stagedFile.absolutePath}' '$safePath'", request.timeoutMs.coerceAtLeast(30_000))
            if (cpRes.exitCode != 0) {
                return shellToCmdResult(request, deviceId, cpRes)
            }
            return okResult(request, deviceId, cpRes.exitCode, cpRes.stdout, cpRes.stderr, buildJsonObject {})
        } finally {
            runCatching { stagedFile.delete() }
        }
    }

    private suspend fun handleFilesDelete(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<FilesDeleteArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "files.delete 參數錯誤：${e.message}")
        }
        val guard = validateAndroidDataPath(args.path, forbidRootItself = true)
        if (!guard.allowed || guard.normalizedPath == null) {
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, guard.reason ?: "路徑不允許")
        }
        val safePath = guard.normalizedPath!!

        val statRes = execShell("ls -ld '$safePath'", request.timeoutMs)
        if (statRes.exitCode != 0) {
            return shellToCmdResult(request, deviceId, statRes)
        }
        val isDirectory = statRes.stdout.trim().startsWith("d")

        val items = if (isDirectory) {
            val listRes = execShell("ls -1 '$safePath'", request.timeoutMs)
            val children = listRes.stdout.lines().map { it.trim() }.filter { it.isNotEmpty() }
            listOf(safePath) + children.map { "$safePath/$it" }
        } else {
            listOf(safePath)
        }

        if (!args.confirm) {
            val preview = EnvelopeCodec.json.encodeToJsonElement(
                FilesDeleteResult(path = safePath, deleted = false, items = items),
            ).jsonObject
            return okResult(request, deviceId, data = preview)
        }

        // 鐵律③：結構化刪除僅允許 rm 或 rm -r，嚴禁 rm -rf
        val deleteCmd = FileListParser.buildDeleteCommand(safePath, isDirectory)
        val delRes = execShell(deleteCmd, request.timeoutMs)
        if (delRes.exitCode != 0) {
            return shellToCmdResult(request, deviceId, delRes)
        }
        val result = EnvelopeCodec.json.encodeToJsonElement(
            FilesDeleteResult(path = safePath, deleted = true, items = items),
        ).jsonObject
        return okResult(request, deviceId, delRes.exitCode, delRes.stdout, delRes.stderr, result)
    }

    private fun handleKeyMapperBind(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<KeyMapperBindArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "keymapper.bind 參數錯誤：${e.message}")
        }
        if (args.keyCombo.isBlank() || args.action.isBlank()) {
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "keyCombo 與 action 不得為空")
        }
        val bindingId = "km-${idGenerator()}"
        val data = EnvelopeCodec.json.encodeToJsonElement(
            KeyMapperBindResult(bindingId = bindingId),
        ).jsonObject
        return okResult(request, deviceId, data = data)
    }

    private suspend fun handleInputKey(request: CmdRequest, deviceId: String): CmdResult {
        val args = runCatching {
            EnvelopeCodec.json.decodeFromJsonElement<InputKeyArgs>(request.args)
        }.getOrElse { e ->
            return errorResult(request, deviceId, ErrorCodes.PROTOCOL_VIOLATION, "input.key 參數錯誤：${e.message}")
        }
        // 鐵律⑤：僅接受安全鍵白名單，KEYCODE_POWER 預設禁用
        val codeInt = SafeKeyCodes.resolveKeyCodeInt(args.keyCode)
            ?: return errorResult(
                request = request,
                deviceId = deviceId,
                code = ErrorCodes.UNSUPPORTED,
                message = "按鍵不在安全白名單內（已攔截）：${args.keyCode}",
            )
        val cmd = if (args.longPress) {
            "input keyevent --longpress $codeInt"
        } else {
            "input keyevent $codeInt"
        }
        val res = execShell(cmd, request.timeoutMs)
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
        private val WM_SIZE_REGEX = Regex("^\\d{3,5}x\\d{3,5}$")
        private const val UI_DUMP_PATH = "/sdcard/window_dump.xml"
        private const val FILE_CHUNK_SIZE_BYTES = 256 * 1024
    }
}
