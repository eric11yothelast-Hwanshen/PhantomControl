package pc.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import pc.shared.protocol.VDisplayCreateArgs
import pc.shared.protocol.VDisplayCreateResult
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 虛擬副屏子進程狀態。
 */
enum class VDisplayState {
    STARTING,
    RUNNING,
    EXITED,
    ERROR,
}

/**
 * 單一虛擬副屏會話資訊。
 */
data class VDisplaySessionInfo(
    val displayId: String,
    val packageName: String,
    val width: Int,
    val height: Int,
    val dpi: Int,
    val state: VDisplayState,
    val exitCode: Int? = null,
    val message: String? = null,
)

/**
 * ADB 裝置連線狀態（與 Shizuku 通道相互獨立）。
 */
data class AdbDeviceStatus(
    val serial: String,
    val state: String,
)

/**
 * 抽象化本機子進程控制介面（便於單元測試以 fake process 驗證生命週期與回呼）。
 */
interface ManagedProcessHandle {
    val isAlive: Boolean
    fun destroy()
    fun onExit(callback: (exitCode: Int) -> Unit)
}

/**
 * 以 JVM [Process] 實作的本機子進程包裝。
 */
class JvmManagedProcessHandle(private val process: Process) : ManagedProcessHandle {
    override val isAlive: Boolean
        get() = process.isAlive

    override fun destroy() {
        process.destroy()
        if (process.isAlive) {
            process.destroyForcibly()
        }
    }

    override fun onExit(callback: (exitCode: Int) -> Unit) {
        process.onExit().thenAccept { proc ->
            callback(runCatching { proc.exitValue() }.getOrDefault(-1))
        }
    }
}

/**
 * scrcpy 3.0+ Tier A 虛擬副屏單 App 串流管理器：
 * - 僅於桌面端透過 `ProcessBuilder` 參數陣列啟動 `scrcpy`（嚴禁 shell 拼接、絕不自動下載）
 * - `packageName` 以 `^[a-zA-Z0-9._]+$` 驗證防注入
 * - `destroy()` 終止 scrcpy 進程，Android 端隨即自動銷毀虛擬顯示器不留殘留
 */
class VDisplayManager(
    private val processFactory: (List<String>) -> ManagedProcessHandle = { cmd ->
        JvmManagedProcessHandle(ProcessBuilder(cmd).redirectErrorStream(true).start())
    },
    private val runAdbDevices: (String) -> Result<String> = { adbExe ->
        runCatching {
            val proc = ProcessBuilder(listOf(adbExe, "devices")).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            out
        }
    },
    private val idGenerator: () -> String = { "vd-${UUID.randomUUID().toString().take(8)}" },
) {
    private val handles = ConcurrentHashMap<String, ManagedProcessHandle>()
    private val _sessions = MutableStateFlow<Map<String, VDisplaySessionInfo>>(emptyMap())
    val sessions: StateFlow<Map<String, VDisplaySessionInfo>> = _sessions.asStateFlow()

    /**
     * 啟動 scrcpy 虛擬副屏單 App 串流。
     */
    fun create(
        scrcpyPath: String,
        args: VDisplayCreateArgs,
        onExited: (displayId: String, exitCode: Int) -> Unit = { _, _ -> },
    ): Result<VDisplayCreateResult> {
        val cmd = buildScrcpyCommand(scrcpyPath, args).getOrElse { return Result.failure(it) }
        val displayId = idGenerator()

        updateSession(
            VDisplaySessionInfo(
                displayId = displayId,
                packageName = args.packageName,
                width = args.width,
                height = args.height,
                dpi = args.dpi,
                state = VDisplayState.STARTING,
            ),
        )

        val handle = try {
            processFactory(cmd)
        } catch (e: Exception) {
            updateSession(
                VDisplaySessionInfo(
                    displayId = displayId,
                    packageName = args.packageName,
                    width = args.width,
                    height = args.height,
                    dpi = args.dpi,
                    state = VDisplayState.ERROR,
                    message = "找不到或無法啟動 scrcpy（${e.message}）。請至官方頁面下載 scrcpy 3.0+ 並指定路徑：$OFFICIAL_DOWNLOAD_URL",
                ),
            )
            return Result.failure(e)
        }

        handles[displayId] = handle
        updateSession(
            VDisplaySessionInfo(
                displayId = displayId,
                packageName = args.packageName,
                width = args.width,
                height = args.height,
                dpi = args.dpi,
                state = VDisplayState.RUNNING,
            ),
        )

        handle.onExit { code ->
            handles.remove(displayId)
            val prev = _sessions.value[displayId]
            if (prev != null) {
                updateSession(
                    prev.copy(
                        state = VDisplayState.EXITED,
                        exitCode = code,
                        message = "scrcpy 已結束（exitCode=$code），虛擬顯示器已銷毀",
                    ),
                )
            }
            onExited(displayId, code)
        }

        return Result.success(VDisplayCreateResult(displayId = displayId, state = VDisplayState.RUNNING.name))
    }

    /**
     * 終止指定虛擬副屏進程（scrcpy 結束即銷毀虛擬顯示器，裝置端無殘留）。
     */
    fun destroy(displayId: String): Boolean {
        val handle = handles.remove(displayId) ?: return false
        handle.destroy()
        val prev = _sessions.value[displayId]
        if (prev != null && prev.state != VDisplayState.EXITED) {
            updateSession(
                prev.copy(
                    state = VDisplayState.EXITED,
                    message = "已手動結束虛擬副屏",
                ),
            )
        }
        return true
    }

    /**
     * 終止所有執行中的虛擬副屏進程（桌面 App 關閉時呼叫）。
     */
    fun destroyAll() {
        for (id in handles.keys.toList()) {
            destroy(id)
        }
    }

    /**
     * 透過桌面端 `adb devices` 檢查 ADB 連線與授權狀態。
     */
    fun checkAdbDevices(adbPath: String = "adb"): Result<List<AdbDeviceStatus>> =
        runAdbDevices(adbPath).map { parseAdbDevices(it) }

    private fun updateSession(info: VDisplaySessionInfo) {
        val next = LinkedHashMap(_sessions.value)
        next[info.displayId] = info
        _sessions.value = next
    }

    companion object {
        const val OFFICIAL_DOWNLOAD_URL: String = "https://github.com/Genymobile/scrcpy/releases"
        private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9._]+$")
        private val ADB_SERIAL_REGEX = Regex("^[a-zA-Z0-9.:_-]+$")
        private val ALLOWED_CODECS = setOf("h264", "h265", "av1")

        /**
         * 驗證參數並組裝 scrcpy 參數陣列（絕不拼接 shell 字串）。
         */
        fun buildScrcpyCommand(scrcpyPath: String, args: VDisplayCreateArgs): Result<List<String>> {
            val pkg = args.packageName.trim()
            if (!PACKAGE_NAME_REGEX.matches(pkg)) {
                return Result.failure(IllegalArgumentException("套件名稱格式無效或含不安全字元：$pkg"))
            }
            if (args.width !in 320..7680 || args.height !in 320..4320) {
                return Result.failure(IllegalArgumentException("解析度超出合理範圍：${args.width}x${args.height}"))
            }
            if (args.dpi !in 72..1200) {
                return Result.failure(IllegalArgumentException("DPI 超出合理範圍：${args.dpi}"))
            }
            val codec = args.videoCodec.trim().lowercase()
            if (codec !in ALLOWED_CODECS) {
                return Result.failure(IllegalArgumentException("不支援的視訊編碼器：$codec"))
            }

            val trimmedPath = scrcpyPath.trim()
            val executable = if (trimmedPath.isEmpty()) {
                "scrcpy"
            } else {
                if (trimmedPath.any { it == '\n' || it == '\r' || it == '\u0000' }) {
                    return Result.failure(IllegalArgumentException("scrcpy 路徑包含非法字元"))
                }
                File(trimmedPath).path
            }

            val cmd = mutableListOf(executable)
            val serial = args.adbSerial?.trim()?.takeIf { it.isNotEmpty() }
            if (serial != null) {
                if (!ADB_SERIAL_REGEX.matches(serial)) {
                    return Result.failure(IllegalArgumentException("ADB 序號格式無效：$serial"))
                }
                cmd += "-s"
                cmd += serial
            }
            cmd += "--new-display=${args.width}x${args.height}/${args.dpi}"
            cmd += "--start-app=$pkg"
            cmd += "--stay-awake"
            cmd += "--video-codec=$codec"
            return Result.success(cmd)
        }

        /**
         * 純函數解析 `adb devices` 輸出。
         */
        fun parseAdbDevices(output: String): List<AdbDeviceStatus> =
            output.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("List of devices") && !it.startsWith("*") }
                .mapNotNull { line ->
                    val parts = line.split(Regex("\\s+"))
                    if (parts.size >= 2) AdbDeviceStatus(parts[0], parts[1]) else null
                }
    }
}
