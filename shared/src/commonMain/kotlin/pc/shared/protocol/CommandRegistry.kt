package pc.shared.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * 通訊協議主版本（不相容變更才遞增）。
 */
const val PROTOCOL_VERSION: Int = 1

/**
 * 命令註冊表版本（向後相容新增命令/欄位時遞增）。
 */
const val PROTOCOL_REGISTRY_VERSION: Int = 12

/**
 * 所有協議錯誤碼常數（對應 docs/PROTOCOL.md §9）。
 */
object ErrorCodes {
    const val AUTH_DENIED = "auth_denied"
    const val CAPABILITY_MISSING = "capability_missing"
    const val COMMAND_TIMEOUT = "command_timeout"
    const val SHELL_FAILED = "shell_failed"
    const val UNSUPPORTED = "unsupported"
    const val PROTOCOL_VIOLATION = "protocol_violation"

    val ALL: Set<String> = setOf(
        AUTH_DENIED,
        CAPABILITY_MISSING,
        COMMAND_TIMEOUT,
        SHELL_FAILED,
        UNSUPPORTED,
        PROTOCOL_VIOLATION,
    )
}

/**
 * 命令註冊表與命令參數／結果模型（對應 docs/PROTOCOL.md §7）。
 */
object CommandRegistry {
    const val VERSION: Int = PROTOCOL_REGISTRY_VERSION

    /** 執行高權限常駐 shell 指令 */
    const val SHELL_EXEC = "shell.exec"

    /** 設定行動網路偏好模式（4g / auto） */
    const val NETWORK_SET_MODE = "network.setMode"

    /** 開啟勿擾模式（DND） */
    const val DND_ENABLE = "dnd.enable"

    /** 關閉勿擾模式（還原快照） */
    const val DND_DISABLE = "dnd.disable"

    /** 凍結指定套件（pm suspend） */
    const val APP_FREEZE = "app.freeze"

    /** 解凍指定套件（pm unsuspend） */
    const val APP_UNFREEZE = "app.unfreeze"

    /** 擷取裝置行程記憶體快照 */
    const val PROC_SNAPSHOT = "proc.snapshot"

    /** 強制停止指定套件（am force-stop） */
    const val APP_FORCE_STOP = "app.forceStop"

    /** 查詢指定套件 AppOps 權限狀態 */
    const val APPOPS_QUERY = "appops.query"

    /** 設定指定套件 AppOps 權限模式 */
    const val APPOPS_SET = "appops.set"

    /** 靜默安裝已分塊傳輸之 APK */
    const val APK_INSTALL = "apk.install"

    /** 全域快取清理（僅允許 pm trim-caches，嚴禁 pm clear） */
    const val APP_CLEAR_CACHE = "app.clearCache"

    /** 設定或還原螢幕解析度、DPI 與更新率 */
    const val DISPLAY_SET = "display.set"

    /** 訂閱 Logcat 即時串流 */
    const val LOGCAT_SUBSCRIBE = "logcat.subscribe"

    /** 退訂 Logcat 串流並終止對應進程 */
    const val LOGCAT_UNSUBSCRIBE = "logcat.unsubscribe"

    /** 寫入裝置剪貼簿 */
    const val CLIPBOARD_SET = "clipboard.set"

    /** 讀取裝置剪貼簿 */
    const val CLIPBOARD_GET = "clipboard.get"

    /** 啟用或停用系統級剪貼簿監聽 */
    const val CLIPBOARD_SET_LISTENER = "clipboard.setListener"

    /** 開啟或關閉灰階專注顯示（含前景白名單暫時還原彩色） */
    const val GRAYSCALE_SET = "grayscale.set"

    /** 傾印裝置當前畫面 UI 節點樹（uiautomator dump） */
    const val UI_HIERARCHY = "ui.hierarchy"

    /** 列出 /sdcard/Android/data 或 /obb 目錄內容 */
    const val FILES_LIST = "files.list"

    /** 自 /sdcard/Android/data 或 /obb 分塊下載檔案 */
    const val FILES_GET = "files.get"

    /** 分塊上傳檔案至 /sdcard/Android/data 或 /obb */
    const val FILES_PUT = "files.put"

    /** 刪除 /sdcard/Android/data 或 /obb 內指定項目（禁止 rm -rf） */
    const val FILES_DELETE = "files.delete"

    /** 綁定跨端按鍵巨集 */
    const val KEYMAPPER_BIND = "keymapper.bind"

    /** 遠端模擬安全按鍵輸入（僅允許安全鍵白名單，KEYCODE_POWER 預設禁用） */
    const val INPUT_KEY = "input.key"

    /** 建立 scrcpy 虛擬副屏單 App 串流（desktop-local 命令，不派發至裝置） */
    const val VDISPLAY_CREATE = "vdisplay.create"

    /** 終止 scrcpy 虛擬副屏進程並銷毀虛擬顯示器（desktop-local 命令） */
    const val VDISPLAY_DESTROY = "vdisplay.destroy"

    /** 本版本支援的已註冊命令集合 */
    val REGISTERED_COMMANDS: Set<String> = setOf(
        SHELL_EXEC,
        NETWORK_SET_MODE,
        DND_ENABLE,
        DND_DISABLE,
        APP_FREEZE,
        APP_UNFREEZE,
        PROC_SNAPSHOT,
        APP_FORCE_STOP,
        APPOPS_QUERY,
        APPOPS_SET,
        APK_INSTALL,
        APP_CLEAR_CACHE,
        DISPLAY_SET,
        LOGCAT_SUBSCRIBE,
        LOGCAT_UNSUBSCRIBE,
        CLIPBOARD_SET,
        CLIPBOARD_GET,
        CLIPBOARD_SET_LISTENER,
        GRAYSCALE_SET,
        UI_HIERARCHY,
        FILES_LIST,
        FILES_GET,
        FILES_PUT,
        FILES_DELETE,
        KEYMAPPER_BIND,
        INPUT_KEY,
        VDISPLAY_CREATE,
        VDISPLAY_DESTROY,
    )

    /** 預設命令逾時時間（毫秒） */
    const val DEFAULT_TIMEOUT_MS: Int = 15_000

    /** 檢查命令是否位於白名單註冊表中 */
    fun isRegistered(cmd: String): Boolean = cmd in REGISTERED_COMMANDS
}

/**
 * `shell.exec` 命令的 args 模型。
 */
@Serializable
data class ShellExecArgs(
    val command: String,
    val timeoutMs: Int? = null,
)

/**
 * `shell.exec` 命令的回傳 data 模型。
 */
@Serializable
data class ShellExecResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
)

/**
 * `network.setMode` 命令的 args 模型（preferred: `"4g"` 或 `"auto"`）。
 */
@Serializable
data class NetworkSetModeArgs(
    val preferred: String,
)

/**
 * `network.setMode` 命令的回傳 data 模型。
 */
@Serializable
data class NetworkSetModeResult(
    val applied: Boolean,
    val actualGen: String,
    val snapshotValue: String? = null,
)

/**
 * 單一套件名稱 args 模型（供 `app.freeze`、`app.unfreeze`、`app.forceStop`、`appops.query` 共用）。
 */
@Serializable
data class AppPackageArgs(
    val packageName: String,
)

/**
 * `dnd.enable` / `dnd.disable` 命令的回傳 data 模型。
 */
@Serializable
data class DndResult(
    val previousMode: String? = null,
)

/**
 * `proc.snapshot` 命令的 args 模型。
 */
@Serializable
data class ProcSnapshotArgs(
    val scope: String = "meminfo",
    val includeBatteryStats: Boolean = false,
)

/**
 * 單一行程記憶體使用項目（單位 MB）。
 */
@Serializable
data class ProcessMemoryEntry(
    val packageName: String,
    val pid: Int,
    val rssMb: Double,
    val pssMb: Double,
)

/**
 * `proc.snapshot` 命令的回傳 data 模型。
 */
@Serializable
data class ProcSnapshotResult(
    val scope: String,
    val processes: List<ProcessMemoryEntry>,
)

/**
 * 單一 AppOps 條目。
 */
@Serializable
data class AppOpEntry(
    val op: String,
    val mode: String,
)

/**
 * `appops.query` 命令的回傳 data 模型。
 */
@Serializable
data class AppOpsQueryResult(
    val packageName: String,
    val ops: List<AppOpEntry>,
)

/**
 * `appops.set` 命令的 args 模型。
 */
@Serializable
data class AppOpsSetArgs(
    val packageName: String,
    val op: String,
    val mode: String,
)

/**
 * `apk.install` 命令的 args 模型。
 */
@Serializable
data class ApkInstallArgs(
    val streamId: String,
    val fileName: String,
    val grantPermissions: Boolean = true,
)

/**
 * `apk.install` 命令的回傳 data 模型。
 */
@Serializable
data class ApkInstallResult(
    val session: String,
    val message: String = "",
)

/**
 * `app.clearCache` 命令的回傳 data 模型。
 */
@Serializable
data class AppClearCacheResult(
    val freedBytes: Long? = null,
    val note: String = "已執行 pm trim-caches 全域釋放快取",
)

/**
 * 顯示設定快照（供 `display.set` 還原使用）。
 */
@Serializable
data class DisplaySnapshot(
    val size: String? = null,
    val density: Int? = null,
    val refreshRate: Float? = null,
)

/**
 * `display.set` 命令的 args 模型。
 */
@Serializable
data class DisplaySetArgs(
    val size: String? = null,
    val density: Int? = null,
    val refreshRate: Float? = null,
    val restore: Boolean = false,
)

/**
 * `display.set` 命令的回傳 data 模型。
 */
@Serializable
data class DisplaySetResult(
    val snapshot: DisplaySnapshot,
)

/**
 * `logcat.subscribe` 命令的 args 模型。
 */
@Serializable
data class LogcatSubscribeArgs(
    val level: String? = null,
    val filter: String? = null,
)

/**
 * `logcat.subscribe` 命令的回傳 data 模型。
 */
@Serializable
data class LogcatSubscribeResult(
    val subscriptionId: String,
)

/**
 * `logcat.unsubscribe` 命令的 args 模型。
 */
@Serializable
data class LogcatUnsubscribeArgs(
    val subscriptionId: String,
)

/**
 * `clipboard.set` 命令的 args 模型。
 */
@Serializable
data class ClipboardSetArgs(
    val text: String,
)

/**
 * `clipboard.get` 命令的回傳 data 模型。
 */
@Serializable
data class ClipboardGetResult(
    val text: String,
)

/**
 * `clipboard.setListener` 命令的 args 模型。
 */
@Serializable
data class ClipboardSetListenerArgs(
    val enabled: Boolean,
)

/**
 * `grayscale.set` 命令的 args 模型。
 */
@Serializable
data class GrayscaleSetArgs(
    val enabled: Boolean,
    val whitelist: List<String> = emptyList(),
)

/**
 * `ui.hierarchy` 命令的 args 模型（format: `"xml"` 或 `"json"`）。
 */
@Serializable
data class UiHierarchyArgs(
    val format: String = "xml",
)

/**
 * `ui.hierarchy` 命令的回傳 data 模型。
 */
@Serializable
data class UiHierarchyResult(
    val format: String,
    val xml: String? = null,
    val json: JsonElement? = null,
)

/**
 * `files.list` 與 `files.get` 共用路徑 args 模型。
 */
@Serializable
data class FilesPathArgs(
    val path: String,
)

/**
 * 單一檔案或目錄項目資訊。
 */
@Serializable
data class FileEntry(
    val name: String,
    val sizeBytes: Long,
    val isDirectory: Boolean,
    val modifiedTime: String,
    val permissions: String,
)

/**
 * `files.list` 命令回傳 data 模型。
 */
@Serializable
data class FilesListResult(
    val path: String,
    val entries: List<FileEntry>,
)

/**
 * `files.get` 命令回傳 data 模型（實際內容以 `cmd.chunk` / `cmd.chunkEnd` 串流回傳）。
 */
@Serializable
data class FilesGetResult(
    val streamId: String,
    val totalBytes: Long,
    val checksum: String,
)

/**
 * `files.put` 命令 args 模型。
 */
@Serializable
data class FilesPutArgs(
    val streamId: String,
    val path: String,
)

/**
 * `files.delete` 命令 args 模型：
 * `confirm = false` 僅回傳即將刪除的項目清單供 GUI 二次確認；`confirm = true` 才執行結構化 `rm` / `rm -r`。
 */
@Serializable
data class FilesDeleteArgs(
    val path: String,
    val confirm: Boolean = false,
)

/**
 * `files.delete` 命令回傳 data 模型。
 */
@Serializable
data class FilesDeleteResult(
    val path: String,
    val deleted: Boolean,
    val items: List<String> = emptyList(),
)

/**
 * `keymapper.bind` 命令 args 模型。
 */
@Serializable
data class KeyMapperBindArgs(
    val keyCombo: String,
    val action: String,
)

/**
 * `keymapper.bind` 命令回傳 data 模型。
 */
@Serializable
data class KeyMapperBindResult(
    val bindingId: String,
)

/**
 * `input.key` 命令 args 模型（僅接受 [SafeKeyCodes] 白名單鍵碼）。
 */
@Serializable
data class InputKeyArgs(
    val keyCode: String,
    val longPress: Boolean = false,
)

/**
 * `input.key` 安全鍵白名單（鐵律⑤：`KEYCODE_POWER` 預設不在白名單內）。
 */
object SafeKeyCodes {
    val ALLOWED_NAME_TO_CODE: Map<String, Int> = mapOf(
        "KEYCODE_VOLUME_UP" to 24,
        "KEYCODE_VOLUME_DOWN" to 25,
        "KEYCODE_VOLUME_MUTE" to 164,
        "KEYCODE_BACK" to 4,
        "KEYCODE_HOME" to 3,
        "KEYCODE_MEDIA_PLAY_PAUSE" to 85,
        "KEYCODE_MEDIA_NEXT" to 87,
        "KEYCODE_MEDIA_PREVIOUS" to 88,
        "KEYCODE_MEDIA_PLAY" to 126,
        "KEYCODE_MEDIA_PAUSE" to 127,
        "KEYCODE_MEDIA_STOP" to 86,
    )

    fun resolveKeyCodeInt(keyCode: String): Int? = ALLOWED_NAME_TO_CODE[keyCode.trim().uppercase()]

    fun isAllowed(keyCode: String): Boolean = resolveKeyCodeInt(keyCode) != null
}

/**
 * `vdisplay.create` 命令 args 模型（desktop-local，不派發至裝置）。
 */
@Serializable
data class VDisplayCreateArgs(
    val width: Int = 1920,
    val height: Int = 1080,
    val dpi: Int = 320,
    val packageName: String,
    val videoCodec: String = "h265",
    val adbSerial: String? = null,
)

/**
 * `vdisplay.create` 命令回傳 data 模型。
 */
@Serializable
data class VDisplayCreateResult(
    val displayId: String,
    val state: String,
)

/**
 * `vdisplay.destroy` 命令 args 模型（desktop-local）。
 */
@Serializable
data class VDisplayDestroyArgs(
    val displayId: String,
)

/**
 * 單筆系統喚醒鎖（WakeLock）條目；版本不可得欄位一律為 null，絕不造假數字。
 */
@Serializable
data class WakelockEntry(
    val tag: String,
    val type: String,
    val uid: Int? = null,
    val pid: Int? = null,
    val packageName: String? = null,
    val heldMs: Long? = null,
    val wakeupCount: Int? = null,
)

/**
 * 標記該 Android 版本 `dumpsys power` / `batterystats` 各欄位可得性。
 */
@Serializable
data class PowerFieldAvailability(
    val wakefulness: Boolean,
    val wakeLocks: Boolean,
    val heldDuration: Boolean,
    val batteryStatsWakeups: Boolean,
)

/**
 * `proc.snapshot`（`scope = "power"`）回傳 data 模型。
 */
@Serializable
data class PowerSnapshotResult(
    val scope: String = "power",
    val wakefulness: String? = null,
    val wakelocks: List<WakelockEntry> = emptyList(),
    val totalWakeups: Int? = null,
    val availability: PowerFieldAvailability,
)
