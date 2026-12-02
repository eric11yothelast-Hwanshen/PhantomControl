package pc.service

import android.content.ComponentName
import android.content.Context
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

    @Keep
    constructor() {
        this.shell = PersistentShell()
        this.telemetryCollector = TelemetryCollector(
            shellRunner = { cmd -> shell.exec(cmd, TELEMETRY_SHELL_TIMEOUT_MS).stdout },
        )
    }

    @Keep
    constructor(@Suppress("UNUSED_PARAMETER") context: Context) {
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

    override fun destroy() {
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
