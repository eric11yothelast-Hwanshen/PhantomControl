package pc.app

import com.sun.jna.Native
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Tlhelp32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 取得桌面目前前景視窗所屬進程名稱之薄封裝介面（便於單元測試注入假實作）。
 */
interface ForegroundProcessProvider {
    fun currentForegroundProcessName(): String?
}

/**
 * Windows 平台 JNA 實作：使用 `User32.GetForegroundWindow` + `GetWindowThreadProcessId` +
 * `Kernel32.CreateToolhelp32Snapshot` 查詢前景視窗進程檔名（如 `idea64.exe`）。
 * 於非 Windows 平台安全降級回傳 `null`。
 */
class WindowsForegroundProcessProvider : ForegroundProcessProvider {

    private val isWindows: Boolean =
        System.getProperty("os.name", "").lowercase().contains("win")

    override fun currentForegroundProcessName(): String? {
        if (!isWindows) return null
        return runCatching {
            val hwnd = User32.INSTANCE.GetForegroundWindow() ?: return@runCatching null
            val pidRef = IntByReference()
            User32.INSTANCE.GetWindowThreadProcessId(hwnd, pidRef)
            val pid = pidRef.value
            if (pid <= 0) return@runCatching null
            lookupProcessNameByPid(pid)
        }.getOrNull()
    }

    private fun lookupProcessNameByPid(pid: Int): String? {
        val snapshot = Kernel32.INSTANCE.CreateToolhelp32Snapshot(
            Tlhelp32.TH32CS_SNAPPROCESS,
            WinDef.DWORD(0),
        )
        if (snapshot == WinNT.INVALID_HANDLE_VALUE) return null
        try {
            val entry = Tlhelp32.PROCESSENTRY32.ByReference()
            if (Kernel32.INSTANCE.Process32First(snapshot, entry)) {
                do {
                    if (entry.th32ProcessID.toInt() == pid) {
                        return Native.toString(entry.szExeFile)
                    }
                } while (Kernel32.INSTANCE.Process32Next(snapshot, entry))
            }
            return null
        } finally {
            Kernel32.INSTANCE.CloseHandle(snapshot)
        }
    }
}

/**
 * 前景進程監控器：每 [pollIntervalMs] 毫秒（預設 2000ms）輪詢前景視窗進程名，
 * 比對目標清單後觸發回呼。
 */
class ForegroundProcessWatcher(
    private val provider: ForegroundProcessProvider = WindowsForegroundProcessProvider(),
    private val pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
) {
    private val _currentProcess = MutableStateFlow<String?>(null)
    val currentProcess: StateFlow<String?> = _currentProcess.asStateFlow()

    private var job: Job? = null

    fun start(
        scope: CoroutineScope,
        watchProcessNames: () -> List<String>,
        isEnabled: () -> Boolean,
        onMatchChanged: suspend (matchedProcess: String?) -> Unit,
    ) {
        stop()
        job = scope.launch {
            var lastMatched: String? = null
            while (isActive) {
                val proc = runCatching { provider.currentForegroundProcessName() }.getOrNull()
                _currentProcess.value = proc
                val matched = if (isEnabled() && proc != null) {
                    watchProcessNames().firstOrNull { it.equals(proc, ignoreCase = true) }
                } else {
                    null
                }
                if (matched != lastMatched) {
                    lastMatched = matched
                    runCatching { onMatchChanged(matched) }
                }
                delayFn(pollIntervalMs)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    companion object {
        const val DEFAULT_POLL_INTERVAL_MS: Long = 2_000L
    }
}
