package pc.agent

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import pc.service.IPhantomAgentService
import pc.service.PhantomAgentService
import pc.service.TelemetryResult
import pc.shared.protocol.CmdErrorDetail
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.ShellExecArgs
import rikka.shizuku.Shizuku
import java.util.UUID

/**
 * Shizuku 權限與服務狀態（對應首頁三段引導）。
 */
enum class ShizukuStatus {
    /** 尚未安裝 Shizuku App */
    NOT_INSTALLED,

    /** 已安裝但 Shizuku 服務尚未啟動（或未授權） */
    NOT_RUNNING,

    /** 已授權且 UserService 就緒 */
    READY,
}

/**
 * 管理 Shizuku 狀態偵測、權限申請與 `IPhantomAgentService` AIDL 綁定。
 * 所有高權限命令一律經由此控制器透過 AIDL 委派至 `agentService`，嚴禁直接呼叫系統指令。
 */
class ShizukuController(private val context: Context) {

    private val _status = MutableStateFlow(ShizukuStatus.NOT_INSTALLED)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    @Volatile
    private var service: IPhantomAgentService? = null

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                service = IPhantomAgentService.Stub.asInterface(binder)
                _status.value = ShizukuStatus.READY
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            refreshStatus()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        service = null
        refreshStatus()
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQUEST_CODE_SHIZUKU && grantResult == PackageManager.PERMISSION_GRANTED) {
                bindUserService()
            }
            refreshStatus()
        }

    fun registerListeners() {
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        refreshStatus()
    }

    fun unregisterListeners() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
    }

    fun refreshStatus() {
        if (!isShizukuInstalled()) {
            _status.value = ShizukuStatus.NOT_INSTALLED
            return
        }
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            _status.value = ShizukuStatus.NOT_RUNNING
            return
        }
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (granted) {
            if (service == null) {
                bindUserService()
            }
            _status.value = ShizukuStatus.READY
        } else {
            _status.value = ShizukuStatus.NOT_RUNNING
        }
    }

    fun requestPermissionIfRunning(): Boolean {
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) return false
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!granted) {
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
        } else {
            bindUserService()
        }
        return true
    }

    fun bindUserService() {
        runCatching {
            val args = PhantomAgentService.createUserServiceArgs(
                packageName = context.packageName,
                versionCode = 1,
                debuggable = false,
            )
            Shizuku.bindUserService(args, userServiceConnection)
        }
    }

    fun unbindUserService() {
        runCatching {
            val args = PhantomAgentService.createUserServiceArgs(
                packageName = context.packageName,
                versionCode = 1,
                debuggable = false,
            )
            Shizuku.unbindUserService(args, userServiceConnection, true)
        }
        service = null
    }

    /**
     * 透過 AIDL 呼叫 `agentService` 採集單幀硬體遙測；服務未綁定或呼叫失敗時回傳 null。
     */
    suspend fun collectTelemetry(): TelemetryResult? = withContext(Dispatchers.IO) {
        val boundService = service ?: return@withContext null
        runCatching { boundService.collectTelemetry() }.getOrNull()
    }

    /**
     * 處理來自 Server 的 `cmd.request`（目前支援 `shell.exec`），透過 AIDL 呼叫 `agentService`。
     */
    suspend fun executeCommand(request: CmdRequest, deviceId: String): CmdResult =
        withContext(Dispatchers.IO) {
            if (request.cmd != CommandRegistry.SHELL_EXEC) {
                return@withContext CmdResult(
                    msgId = UUID.randomUUID().toString(),
                    replyTo = request.msgId,
                    deviceId = deviceId,
                    ts = System.currentTimeMillis(),
                    cmd = request.cmd,
                    ok = false,
                    error = CmdErrorDetail(
                        code = ErrorCodes.CAPABILITY_MISSING,
                        message = "裝置不支援命令：${request.cmd}",
                    ),
                )
            }

            val boundService = service
            if (boundService == null) {
                return@withContext CmdResult(
                    msgId = UUID.randomUUID().toString(),
                    replyTo = request.msgId,
                    deviceId = deviceId,
                    ts = System.currentTimeMillis(),
                    cmd = request.cmd,
                    ok = false,
                    error = CmdErrorDetail(
                        code = ErrorCodes.CAPABILITY_MISSING,
                        message = "Shizuku UserService 尚未綁定",
                    ),
                )
            }

            val args = runCatching {
                EnvelopeCodec.json.decodeFromJsonElement<ShellExecArgs>(request.args)
            }.getOrElse { e ->
                return@withContext CmdResult(
                    msgId = UUID.randomUUID().toString(),
                    replyTo = request.msgId,
                    deviceId = deviceId,
                    ts = System.currentTimeMillis(),
                    cmd = request.cmd,
                    ok = false,
                    error = CmdErrorDetail(
                        code = ErrorCodes.PROTOCOL_VIOLATION,
                        message = "shell.exec 參數格式錯誤：${e.message}",
                    ),
                )
            }

            if (AgentCommandGuard.isBlocked(args.command)) {
                return@withContext CmdResult(
                    msgId = UUID.randomUUID().toString(),
                    replyTo = request.msgId,
                    deviceId = deviceId,
                    ts = System.currentTimeMillis(),
                    cmd = request.cmd,
                    ok = false,
                    error = CmdErrorDetail(
                        code = ErrorCodes.UNSUPPORTED,
                        message = "安全原則攔截：禁止執行危險指令",
                    ),
                )
            }

            val timeoutMs = args.timeoutMs ?: request.timeoutMs
            val shellResult = runCatching {
                boundService.exec(args.command, timeoutMs)
            }.getOrElse { e ->
                return@withContext CmdResult(
                    msgId = UUID.randomUUID().toString(),
                    replyTo = request.msgId,
                    deviceId = deviceId,
                    ts = System.currentTimeMillis(),
                    cmd = request.cmd,
                    ok = false,
                    error = CmdErrorDetail(
                        code = ErrorCodes.SHELL_FAILED,
                        message = "AIDL 呼叫失敗：${e.message}",
                    ),
                )
            }

            if (shellResult.timedOut) {
                return@withContext CmdResult(
                    msgId = UUID.randomUUID().toString(),
                    replyTo = request.msgId,
                    deviceId = deviceId,
                    ts = System.currentTimeMillis(),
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
            CmdResult(
                msgId = UUID.randomUUID().toString(),
                replyTo = request.msgId,
                deviceId = deviceId,
                ts = System.currentTimeMillis(),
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

    private fun isShizukuInstalled(): Boolean = runCatching {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    }.getOrDefault(false)

    companion object {
        const val SHIZUKU_PACKAGE: String = "moe.shizuku.privileged.api"
        private const val REQUEST_CODE_SHIZUKU: Int = 48071
    }
}
