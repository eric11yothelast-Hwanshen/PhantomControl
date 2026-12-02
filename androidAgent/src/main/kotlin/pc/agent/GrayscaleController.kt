package pc.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pc.service.ShellResult

/**
 * Android 端灰階專注控制器：
 * - 啟用前快照 `accessibility_display_daltonizer_enabled` 與 `accessibility_display_daltonizer` 原值。
 * - 每 2 秒透過 `dumpsys activity activities`（fallback `dumpsys window | grep mCurrentFocus`）輪詢前景套件：
 *   - 進入白名單套件時暫時還原彩色並記錄狀態；
 *   - 離開白名單套件時自動重新套用灰階。
 * - 停用時立即停止輪詢並還原快照原值（無快照時寫入 `enabled = 0`）。
 */
class GrayscaleController(
    private val execShell: suspend (command: String, timeoutMs: Int) -> ShellResult,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
) {
    private data class DaltonizerSnapshot(
        val enabledValue: String?,
        val modeValue: String?,
    )

    @Volatile
    private var snapshot: DaltonizerSnapshot? = null

    @Volatile
    private var active: Boolean = false

    @Volatile
    private var temporarilyRestoredForWhitelist: Boolean = false

    @Volatile
    private var whitelist: Set<String> = emptySet()

    private var pollJob: Job? = null

    val isTemporarilyRestored: Boolean get() = temporarilyRestoredForWhitelist
    val isActive: Boolean get() = active

    suspend fun setGrayscale(enabled: Boolean, whitelistPackages: List<String> = emptyList(), timeoutMs: Int = 5_000): Boolean {
        return if (enabled) {
            enable(whitelistPackages, timeoutMs)
        } else {
            disable(timeoutMs)
        }
    }

    private suspend fun enable(whitelistPackages: List<String>, timeoutMs: Int): Boolean {
        if (snapshot == null) {
            val origEnabled = execShell("settings get secure $KEY_DALTONIZER_ENABLED", timeoutMs)
                .stdout.trim().takeIf { it.isNotBlank() && it != "null" }
            val origMode = execShell("settings get secure $KEY_DALTONIZER_MODE", timeoutMs)
                .stdout.trim().takeIf { it.isNotBlank() && it != "null" }
            snapshot = DaltonizerSnapshot(enabledValue = origEnabled, modeValue = origMode)
        }

        val r1 = execShell("settings put secure $KEY_DALTONIZER_ENABLED 1", timeoutMs)
        val r2 = execShell("settings put secure $KEY_DALTONIZER_MODE 0", timeoutMs)
        if (r1.exitCode != 0 || r2.exitCode != 0) return false

        active = true
        temporarilyRestoredForWhitelist = false
        whitelist = whitelistPackages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()

        pollJob?.cancel()
        if (whitelist.isNotEmpty()) {
            pollJob = scope.launch {
                while (isActive && active) {
                    delay(pollIntervalMs)
                    runCatching { pollWhitelistOnce(timeoutMs) }
                }
            }
        }
        return true
    }

    /**
     * 單次前景套件檢查與暫時還原狀態機（抽出為 internal 方便單元測試直接驅動）。
     */
    internal suspend fun pollWhitelistOnce(timeoutMs: Int = 5_000): String? {
        if (!active) return null
        val activitiesOut = execShell("dumpsys activity activities", timeoutMs).stdout
        var pkg = parseForegroundPackage(activitiesOut)
        if (pkg == null) {
            val windowOut = execShell("dumpsys window | grep mCurrentFocus", timeoutMs).stdout
            pkg = parseForegroundPackage("", windowOut)
        }

        val inWhitelist = pkg != null && pkg in whitelist
        if (inWhitelist && !temporarilyRestoredForWhitelist) {
            execShell("settings put secure $KEY_DALTONIZER_ENABLED 0", timeoutMs)
            temporarilyRestoredForWhitelist = true
        } else if (!inWhitelist && temporarilyRestoredForWhitelist) {
            execShell("settings put secure $KEY_DALTONIZER_ENABLED 1", timeoutMs)
            execShell("settings put secure $KEY_DALTONIZER_MODE 0", timeoutMs)
            temporarilyRestoredForWhitelist = false
        }
        return pkg
    }

    suspend fun disable(timeoutMs: Int = 5_000): Boolean {
        active = false
        temporarilyRestoredForWhitelist = false
        pollJob?.cancel()
        pollJob = null

        val snap = snapshot
        snapshot = null

        val enabledVal = snap?.enabledValue ?: "0"
        val r1 = execShell("settings put secure $KEY_DALTONIZER_ENABLED $enabledVal", timeoutMs)
        if (snap?.modeValue != null) {
            execShell("settings put secure $KEY_DALTONIZER_MODE ${snap.modeValue}", timeoutMs)
        }
        return r1.exitCode == 0
    }

    companion object {
        const val KEY_DALTONIZER_ENABLED: String = "accessibility_display_daltonizer_enabled"
        const val KEY_DALTONIZER_MODE: String = "accessibility_display_daltonizer"
        const val DEFAULT_POLL_INTERVAL_MS: Long = 2_000L

        private val TOP_RESUMED_REGEX = Regex("""topResumedActivity=ActivityRecord\{[^}]*\s+([a-zA-Z0-9._]+)/""")
        private val RESUMED_ACTIVITY_REGEX = Regex("""mResumedActivity:\s*ActivityRecord\{[^}]*\s+([a-zA-Z0-9._]+)/""")
        private val CURRENT_FOCUS_REGEX = Regex("""mCurrentFocus=Window\{[^}]*\s+([a-zA-Z0-9._]+)/""")

        /**
         * 解析 `dumpsys activity activities` 或 `dumpsys window` 輸出以取得目前前景套件名稱。
         */
        fun parseForegroundPackage(
            dumpsysActivity: String,
            dumpsysWindow: String = "",
        ): String? {
            TOP_RESUMED_REGEX.find(dumpsysActivity)?.groupValues?.getOrNull(1)?.let { return it }
            RESUMED_ACTIVITY_REGEX.find(dumpsysActivity)?.groupValues?.getOrNull(1)?.let { return it }
            CURRENT_FOCUS_REGEX.find(dumpsysWindow)?.groupValues?.getOrNull(1)?.let { return it }
            CURRENT_FOCUS_REGEX.find(dumpsysActivity)?.groupValues?.getOrNull(1)?.let { return it }
            return null
        }
    }
}
