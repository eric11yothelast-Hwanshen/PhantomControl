package pc.service

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.Keep
import rikka.shizuku.Shizuku
import kotlin.system.exitProcess

/**
 * Shizuku UserService 實作（以 UID 2000 權限於獨立進程執行）。
 * 不得持有任何 UI 元件，所有回傳值必須可透過 AIDL 序列化。
 */
@Keep
class PhantomAgentService : IPhantomAgentService.Stub {

    private val shell: PersistentShell
    private val telemetryCollector: TelemetryCollector
    private val serviceContext: Context?

    @Volatile
    private var clipboardCallback: IPhantomClipboardCallback? = null

    private var clipChangedListener: ClipboardManager.OnPrimaryClipChangedListener? = null

    @Keep
    constructor() {
        this.serviceContext = null
        this.shell = PersistentShell()
        this.telemetryCollector = TelemetryCollector(
            shellRunner = { cmd -> shell.exec(cmd, TELEMETRY_SHELL_TIMEOUT_MS).stdout },
        )
    }

    @Keep
    constructor(context: Context) {
        this.serviceContext = context
        this.shell = PersistentShell()
        this.telemetryCollector = TelemetryCollector(
            shellRunner = { cmd -> shell.exec(cmd, TELEMETRY_SHELL_TIMEOUT_MS).stdout },
        )
    }

    override fun exec(command: String?, timeoutMs: Int): ShellResult {
        val cmd = command.orEmpty()
        if (cmd.isBlank()) {
            return ShellResult(
                exitCode = 1,
                stdout = "",
                stderr = "指令不可為空",
                timedOut = false,
            )
        }
        return shell.exec(cmd, timeoutMs)
    }

    override fun collectTelemetry(): TelemetryResult = telemetryCollector.collect()

    override fun setClipboardListener(cb: IPhantomClipboardCallback?) {
        val ctx = serviceContext ?: return
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            clipChangedListener?.let { old ->
                runCatching { cm.removePrimaryClipChangedListener(old) }
            }
            clipChangedListener = null
            clipboardCallback = cb

            if (cb != null) {
                val listener = ClipboardManager.OnPrimaryClipChangedListener {
                    runCatching {
                        val clip = cm.primaryClip
                        val text = clip?.takeIf { it.itemCount > 0 }
                            ?.getItemAt(0)
                            ?.coerceToText(ctx)
                            ?.toString()
                            ?: return@runCatching
                        clipboardCallback?.onClipboardChanged(text, System.currentTimeMillis())
                    }
                }
                clipChangedListener = listener
                runCatching { cm.addPrimaryClipChangedListener(listener) }
            }
        }
    }

    override fun setClipboard(text: String?): ClipboardResult {
        val ctx = serviceContext
            ?: return ClipboardResult(ok = false, error = "UserService 無 Context，無法存取 ClipboardManager")
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return ClipboardResult(ok = false, error = "無法取得 ClipboardManager")
        val content = text.orEmpty()
        return runCatching {
            val clip = ClipData.newPlainText("PhantomControl", content)
            cm.setPrimaryClip(clip)
            ClipboardResult(ok = true, text = content)
        }.getOrElse { e ->
            ClipboardResult(ok = false, error = "寫入剪貼簿失敗：${e.message}")
        }
    }

    override fun getClipboard(): ClipboardResult {
        val ctx = serviceContext
            ?: return ClipboardResult(ok = false, error = "UserService 無 Context，無法存取 ClipboardManager")
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return ClipboardResult(ok = false, error = "無法取得 ClipboardManager")
        return runCatching {
            val text = cm.primaryClip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.coerceToText(ctx)
                ?.toString()
                .orEmpty()
            ClipboardResult(ok = true, text = text)
        }.getOrElse { e ->
            ClipboardResult(ok = false, error = "讀取剪貼簿失敗：${e.message}")
        }
    }

    override fun destroy() {
        setClipboardListener(null)
        shell.close()
        exitProcess(0)
    }

    companion object {
        private const val SERVICE_PROCESS_SUFFIX = "phantom_service"
        private const val TELEMETRY_SHELL_TIMEOUT_MS = 3_000

        /**
         * 依 Shizuku-API 規範建立 UserServiceArgs，供 App 端呼叫 `Shizuku.bindUserService`。
         */
        @JvmStatic
        fun createUserServiceArgs(
            packageName: String,
            versionCode: Int = 1,
            debuggable: Boolean = false,
        ): Shizuku.UserServiceArgs =
            Shizuku.UserServiceArgs(
                ComponentName(packageName, PhantomAgentService::class.java.name),
            )
                .daemon(false)
                .processNameSuffix(SERVICE_PROCESS_SUFFIX)
                .debuggable(debuggable)
                .version(versionCode)
    }
}
