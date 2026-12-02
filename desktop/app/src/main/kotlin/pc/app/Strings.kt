package pc.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * 桌面端語言三態設定（與 Android 端 AppLanguageMode 同構）。
 */
enum class AppLanguage(val code: String) {
    SYSTEM("system"),
    ZH_TW("zh-TW"),
    EN("en"),
    ;

    companion object {
        fun fromCode(raw: String?): AppLanguage = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "zh-tw", "zh_tw", "zh" -> ZH_TW
            "en" -> EN
            else -> SYSTEM
        }
    }
}

/**
 * 桌面端集中字串資源解析器（英文為基底，繁體中文台灣用語對照）：
 * - 透過 [languageFlow] 驅動 Compose 即時重組，不需重啟視窗。
 * - [AppLanguage.SYSTEM] 跟隨 JVM 預設語系：`zh` 開頭顯示繁體中文，其餘顯示英文。
 */
object DesktopStrings {
    private val _languageFlow = MutableStateFlow(AppLanguage.SYSTEM)
    val languageFlow: StateFlow<AppLanguage> = _languageFlow.asStateFlow()

    fun setLanguage(language: AppLanguage) {
        _languageFlow.value = language
    }

    fun resolveIsZhTw(
        language: AppLanguage = _languageFlow.value,
        systemLocale: Locale = Locale.getDefault(),
    ): Boolean = when (language) {
        AppLanguage.ZH_TW -> true
        AppLanguage.EN -> false
        AppLanguage.SYSTEM -> systemLocale.language.lowercase(Locale.ROOT).startsWith("zh")
    }

    fun get(
        key: String,
        vararg args: Any,
        language: AppLanguage = _languageFlow.value,
        systemLocale: Locale = Locale.getDefault(),
    ): String {
        val useZh = resolveIsZhTw(language, systemLocale)
        val template = if (useZh) {
            zhTwMap[key] ?: enMap[key] ?: key
        } else {
            enMap[key] ?: key
        }
        return if (args.isEmpty()) template else runCatching { String.format(Locale.ROOT, template, *args) }.getOrDefault(template)
    }

    @Composable
    fun s(key: String, vararg args: Any): String {
        val lang by languageFlow.collectAsState()
        return get(key = key, args = args, language = lang)
    }

    val enMap: Map<String, String> = mapOf(
        // Shared terminology (H4 canonical table - 20+ terms aligned with Android)
        "app_window_title" to "PhantomControl",
        "nav_dashboard" to "Dashboard",
        "nav_scenes" to "Scenes",
        "nav_processes" to "Processes",
        "nav_maintenance" to "Maintenance",
        "nav_clipboard" to "Clipboard",
        "nav_focus" to "Focus",
        "nav_files" to "Files",
        "nav_key_mapper" to "Key Mapper",
        "nav_virtual_display" to "Virtual Display",
        "nav_wakelock" to "Wakelock",
        "nav_logcat" to "Logcat",
        "nav_settings" to "Settings",
        "nav_about" to "About",
        "term_agent" to "Agent",
        "term_server" to "Server",
        "term_connect" to "Connect",
        "term_disconnect" to "Disconnect",
        "term_connected" to "Connected",
        "term_disconnected" to "Disconnected",
        "term_language" to "Language",

        // Language names
        "lang_system" to "System",
        "lang_zh_tw" to "繁體中文",
        "lang_en" to "English",

        // ServerTopBar
        "topbar_devices_connected" to "%d device(s) connected",
        "topbar_no_devices" to "No devices connected",
        "topbar_lan_hint" to "%s (enter this on phone) | Port: %d | Allow firewall if blocked",
        "topbar_no_lan_ip" to "Server running (port %d), no LAN IPv4 found — check Wi-Fi",
        "topbar_server_stopped" to "Server stopped",
        "topbar_server_start_failed" to "Failed to start server",
        "topbar_show_qr" to "Show Pairing QR",
        "topbar_show_token" to "Show Token",
        "topbar_hide_token" to "Hide Token",
        "topbar_stop_server" to "Stop Server",
        "topbar_start_server" to "Start Server",

        // QR Pairing Dialog
        "qr_dialog_title" to "Phone Quick Pairing QR",
        "qr_token_warning" to "This QR contains your auth token. Do not show it to others.",
        "qr_no_lan_ip" to "No usable LAN IPv4 address found. Please connect your PC to Wi-Fi or Ethernet.",
        "qr_select_nic" to "Select network adapter IP for your phone:",
        "qr_gen_failed" to "Failed to generate QR code",
        "qr_pc_summary" to "PC: %s  |  Address: %s:%d",
        "qr_firewall_title" to "Windows Firewall (if phone cannot connect or port changed)",
        "qr_firewall_desc" to "If the phone times out due to firewall, run this command in an Administrator terminal:",
        "qr_firewall_copy" to "Copy Firewall Command",
        "qr_firewall_copied" to "Firewall Command Copied",
        "common_close" to "Close",
        "common_cancel" to "Cancel",
        "common_confirm" to "Confirm",
        "common_refresh" to "Refresh",
        "common_apply" to "Apply",
        "common_restore" to "Restore",
        "common_reset" to "Reset",
        "common_save" to "Save",
        "common_add" to "Add",
        "common_remove" to "Remove",
        "common_enable" to "Enable",
        "common_disable" to "Disable",

        // Page subtitles (simple language for P5-05 & panels)
        "subtitle_dashboard" to "Live phone status, battery, CPU, memory, and network",
        "subtitle_scenes" to "One-tap profiles to freeze apps and adjust device settings",
        "subtitle_processes" to "Inspect running apps and control background permissions",
        "subtitle_maintenance" to "Install APKs, clear cache, and adjust display settings",
        "subtitle_logcat" to "Stream and filter real-time Android system logs",
        "subtitle_clipboard" to "Copy text seamlessly between phone and PC",
        "subtitle_focus" to "Pomodoro timer with grayscale screen and app whitelist",
        "subtitle_files" to "Browse, upload, and download files on your phone",
        "subtitle_key_mapper" to "Map PC shortcuts and phone media/volume keys",
        "subtitle_virtual_display" to "Create a virtual screen and mirror via scrcpy",
        "subtitle_wakelock" to "Find apps keeping your phone awake and draining battery",
        "subtitle_settings" to "Customize server, appearance, buffers, and updates",
        "subtitle_about" to "App version, license, and in-app updates",

        // Dashboard empty & status
        "dashboard_empty" to "No phone connected yet. Open PhantomControl on your phone and pair to see live stats here.",
        "dashboard_select_device" to "Select a connected device to view details.",
        "dashboard_cpu_max_mhz" to "Max %d MHz",
        "theme_dark" to "Dark",
        "theme_light" to "Light",
        "reduce_motion" to "Reduce Motion",
    )

    val zhTwMap: Map<String, String> = mapOf(
        // 雙端共用詞彙（H4 唯一準據）
        "app_window_title" to "幻控 PhantomControl",
        "nav_dashboard" to "儀表板",
        "nav_scenes" to "場景",
        "nav_processes" to "處理程序",
        "nav_maintenance" to "維護",
        "nav_clipboard" to "剪貼簿",
        "nav_focus" to "專注",
        "nav_files" to "檔案",
        "nav_key_mapper" to "按鍵映射",
        "nav_virtual_display" to "虛擬副屏",
        "nav_wakelock" to "喚醒鎖",
        "nav_logcat" to "Logcat",
        "nav_settings" to "設定",
        "nav_about" to "關於",
        "term_agent" to "代理程式",
        "term_server" to "伺服器",
        "term_connect" to "連線",
        "term_disconnect" to "中斷連線",
        "term_connected" to "已連線",
        "term_disconnected" to "未連線",
        "term_language" to "語言",

        // 語言名稱
        "lang_system" to "跟隨系統",
        "lang_zh_tw" to "繁體中文",
        "lang_en" to "English",

        // 頂部伺服器列
        "topbar_devices_connected" to "已連線 %d 台裝置",
        "topbar_no_devices" to "尚未有裝置連線",
        "topbar_lan_hint" to "%s（手機請填這個）｜埠號：%d｜若連不上請確認防火牆已放行",
        "topbar_no_lan_ip" to "伺服器執行中（埠號 %d），找不到區網 IPv4，請確認已連上 Wi-Fi",
        "topbar_server_stopped" to "伺服器已停止",
        "topbar_server_start_failed" to "伺服器啟動失敗",
        "topbar_show_qr" to "顯示配對 QR",
        "topbar_show_token" to "顯示 Token",
        "topbar_hide_token" to "隱藏 Token",
        "topbar_stop_server" to "停止伺服器",
        "topbar_start_server" to "啟動伺服器",

        // QR 配對對話框
        "qr_dialog_title" to "手機快速配對 QR",
        "qr_token_warning" to "QR 內含連線 Token，請勿在他人面前顯示。",
        "qr_no_lan_ip" to "找不到可用的區域網路 IPv4，請確認電腦已連上 Wi-Fi 或有線網路。",
        "qr_select_nic" to "選擇要給手機連線的網卡 IP：",
        "qr_gen_failed" to "QR 產生失敗",
        "qr_pc_summary" to "電腦名稱：%s  ｜  位址：%s:%d",
        "qr_firewall_title" to "Windows 防火牆說明（手機連不上或更改埠號時）",
        "qr_firewall_desc" to "若手機顯示連線逾時，請以系統管理員身分開啟終端機執行下方指令：",
        "qr_firewall_copy" to "複製防火牆指令",
        "qr_firewall_copied" to "已複製防火牆指令",
        "common_close" to "關閉",
        "common_cancel" to "取消",
        "common_confirm" to "確認",
        "common_refresh" to "重新整理",
        "common_apply" to "套用",
        "common_restore" to "還原",
        "common_reset" to "重設",
        "common_save" to "儲存",
        "common_add" to "新增",
        "common_remove" to "移除",
        "common_enable" to "開啟",
        "common_disable" to "關閉",

        // 各頁一句白話說明
        "subtitle_dashboard" to "即時查看手機電量、CPU、記憶體與網路狀態",
        "subtitle_scenes" to "一鍵切換情境模式，自動凍結指定 App 與調整設定",
        "subtitle_processes" to "檢視執行中的處理程序與背景權限控制",
        "subtitle_maintenance" to "快速安裝 APK、釋放快取與調整顯示設定",
        "subtitle_logcat" to "即時檢視與過濾 Android 系統日誌",
        "subtitle_clipboard" to "手機和電腦互相複製文字",
        "subtitle_focus" to "番茄鐘專注模式，自動切換灰階並保護白名單 App",
        "subtitle_files" to "瀏覽、上傳與下載手機檔案",
        "subtitle_key_mapper" to "自訂電腦快捷鍵與手機藍牙／音量按鍵連動",
        "subtitle_virtual_display" to "建立虛擬螢幕並透過 scrcpy 投射畫面",
        "subtitle_wakelock" to "找出讓手機耗電不睡覺的 App",
        "subtitle_settings" to "自訂伺服器、外觀、緩衝上限與更新設定",
        "subtitle_about" to "版本資訊、授權條款與程式內更新",

        // 儀表板空狀態
        "dashboard_empty" to "還沒有手機連上來。打開手機上的幻控，連線後這裡會自動更新。",
        "dashboard_select_device" to "請點選一台已連線裝置查看詳細狀態。",
        "dashboard_cpu_max_mhz" to "最高 %d MHz",
        "theme_dark" to "深色",
        "theme_light" to "淺色",
        "reduce_motion" to "減少動畫",
    )
}
