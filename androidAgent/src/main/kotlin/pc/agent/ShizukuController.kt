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
import pc.service.IPhantomAgentService
import pc.service.PhantomAgentService
import pc.service.TelemetryResult
import pc.shared.protocol.CmdErrorDetail
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.ErrorCodes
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
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (granted && service == null) {
            bindUserService()
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        unbindUserService()
        _status.value = if (isShizukuInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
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

    val streamAssembler: StreamAssembler = StreamAssembler(context.cacheDir)

    @Volatile
    private var logcatManager: LogcatSessionManager? = null

    @Volatile
    private var clipboardEventHandler: ((String, Long) -> Unit)? = null

    private val clipboardCallbackStub = object : pc.service.IPhantomClipboardCallback.Stub() {
        override fun onClipboardChanged(text: String?, deviceTs: Long) {
            if (text != null) {
                clipboardEventHandler?.invoke(text, deviceTs)
            }
        }
    }

    @Volatile
    private var frameSender: (suspend (pc.shared.protocol.PcMessage) -> Unit)? = null

    fun attachLogcatManager(manager: LogcatSessionManager) {
        logcatManager = manager
    }

    fun attachClipboardEventHandler(handler: (text: String, deviceTs: Long) -> Unit) {
        clipboardEventHandler = handler
    }

    fun attachFrameSender(sender: suspend (pc.shared.protocol.PcMessage) -> Unit) {
        frameSender = sender
    }

    private val clipboardBridge = object : AgentClipboardBridge {
        override fun setClipboard(text: String): pc.service.ClipboardResult {
            val boundService = service ?: return pc.service.ClipboardResult(false, error = "UserService 未綁定")
            return runCatching { boundService.setClipboard(text) }
                .getOrElse { e -> pc.service.ClipboardResult(false, error = e.message.orEmpty()) }
        }

        override fun getClipboard(): pc.service.ClipboardResult {
            val boundService = service ?: return pc.service.ClipboardResult(false, error = "UserService 未綁定")
            return runCatching { boundService.getClipboard() }
                .getOrElse { e -> pc.service.ClipboardResult(false, error = e.message.orEmpty()) }
        }

        override fun setListenerEnabled(enabled: Boolean): Boolean {
            val boundService = service ?: return false
            return runCatching {
                boundService.setClipboardListener(if (enabled) clipboardCallbackStub else null)
                true
            }.getOrDefault(false)
        }
    }

    private fun currentExecutor(): AgentCommandExecutor = AgentCommandExecutor(
        execShell = { cmd, timeoutMs ->
            val boundService = service
                ?: throw IllegalStateException("Shizuku UserService 尚未綁定")
            boundService.exec(cmd, timeoutMs)
        },
        detectCellularGen = {
            val boundService = service
            if (boundService == null) {
                "unknown"
            } else {
                val out = runCatching { boundService.exec("dumpsys connectivity", 3_000).stdout }.getOrDefault("")
                pc.service.TelemetryCollector.parseNetworkType(out).second ?: "unknown"
            }
        },
        streamAssembler = streamAssembler,
        logcatSessionManager = logcatManager,
        clipboardBridge = clipboardBridge,
        sendFrame = { msg -> frameSender?.invoke(msg) },
    )

    private val commandExecutor: AgentCommandExecutor by lazy { currentExecutor() }

    /**
     * 處理來自 Server 的 `cmd.request`，透過 [AgentCommandExecutor] 與 AIDL 呼叫 `agentService`。
     */
    suspend fun executeCommand(request: CmdRequest, deviceId: String): CmdResult =
        withContext(Dispatchers.IO) {
            if (service == null) {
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
            runCatching {
                commandExecutor.execute(request, deviceId)
            }.getOrElse { e ->
                CmdResult(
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
