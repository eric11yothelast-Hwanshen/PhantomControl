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

        // Desktop Settings Panel (P5-06)
        "settings_cat_general" to "General & Appearance",
        "settings_cat_server" to "Server & Buffers",
        "settings_cat_features" to "Integrations & Tools",
        "settings_cat_security" to "Updates & Security",
        "dset_theme" to "Theme",
        "dset_theme_desc" to "Switch between dark and light interface",
        "dset_density" to "UI Density",
        "dset_density_desc" to "Choose Compact or Standard spacing",
        "density_compact" to "Compact",
        "density_standard" to "Standard",
        "dset_font_scale" to "Font Scale",
        "dset_font_scale_desc" to "Adjust text size across desktop panels",
        "dset_reduce_motion_desc" to "Disable page transition and card animations",
        "dset_remember_window" to "Remember Window Size",
        "dset_remember_window_desc" to "Restore window width and height on next launch",
        "dset_port" to "Server Port",
        "dset_port_desc" to "WebSocket listening port (default 48071; restart server to apply)",
        "dset_listen_host" to "Listen Interface",
        "dset_listen_host_desc" to "0.0.0.0 for all interfaces or bind to a specific LAN IP",
        "dset_auto_start" to "Auto Start Server",
        "dset_auto_start_desc" to "Automatically start the server when desktop app opens",
        "dset_heartbeat" to "Heartbeat Interval (s)",
        "dset_heartbeat_desc" to "Seconds between connection health pings",
        "dset_telemetry_points" to "Telemetry Max Points",
        "dset_telemetry_points_desc" to "Max telemetry frames kept per device (10–300)",
        "dset_logcat_lines" to "Logcat Max Lines",
        "dset_logcat_lines_desc" to "Max logcat lines kept in ring buffer (100–10000)",
        "dset_clipboard_sync" to "Clipboard Sync",
        "dset_clipboard_sync_desc" to "Sync copied text between PC and connected phone",
        "dset_hotkeys" to "Global Hotkeys",
        "dset_hotkeys_desc" to "Enable desktop media and shortcut key forwarding",
        "dset_scrcpy_path" to "scrcpy Executable Path",
        "dset_scrcpy_path_desc" to "Leave blank to use scrcpy from system PATH",
        "dset_auto_update" to "Auto Check Updates",
        "dset_auto_update_desc" to "Check GitHub Releases automatically on launch",
        "dset_update_channel" to "Update Channel",
        "dset_update_channel_desc" to "Stable releases or Beta pre-releases",
        "channel_stable" to "Stable",
        "channel_beta" to "Beta",
        "dset_regen_token" to "Regenerate Auth Token",
        "dset_regen_token_desc" to "Warning: all paired devices must re-pair with the new token",
        "dset_regen_token_confirm" to "Regenerate token now? Existing paired phones will be disconnected and must scan the new QR.",
        "dset_reset_defaults" to "Reset All Settings",
        "dset_reset_defaults_desc" to "Restore desktop settings to factory defaults",
        "dset_search_placeholder" to "Search settings…",

        // About & Updater (P5-07)
        "about_desc" to "Cross-device Android & Windows control and telemetry hub.",
        "about_version" to "Desktop Version: %s",
        "about_license" to "License: GNU GPL-3.0",
        "about_github_btn" to "Open GitHub Repository",
        "update_check_btn" to "Check for Updates",
        "update_checking" to "Checking for updates…",
        "update_up_to_date" to "You are already on the latest version.",
        "update_available" to "New version available: %s (SHA-256 verified)",
        "update_manual_available" to "New version %s found without .sha256 asset — open Release page to download manually.",
        "update_download_install" to "Download, Verify & Install",
        "update_downloading" to "Downloading & verifying: %d%%",
        "update_checksum_failed" to "SHA-256 checksum mismatch! Installation aborted (fail-closed).",
        "update_manual_download" to "Open Release Page",
        "update_failed" to "Update failed: %s",

        // Connection Health Banner (P5-08)
        "dhealth_stopped_title" to "Server Stopped",
        "dhealth_stopped_desc" to "Start the local server so your Android phone can connect.",
        "dhealth_no_device_title" to "Waiting for Phone Connection",
        "dhealth_no_device_desc" to "Server is running. Scan the Pairing QR from your Android phone on the same Wi-Fi.",
        "dhealth_firewall_title" to "No LAN Address / Firewall Check Needed",
        "dhealth_firewall_desc" to "No active LAN IPv4 address detected, or Windows Firewall may be blocking TCP 48071.",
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

        // 桌面設定頁（P5-06）
        "settings_cat_general" to "一般與外觀",
        "settings_cat_server" to "伺服器與緩衝",
        "settings_cat_features" to "整合與工具",
        "settings_cat_security" to "更新與安全",
        "dset_theme" to "佈景主題",
        "dset_theme_desc" to "切換深色或淺色介面風格",
        "dset_density" to "介面密度",
        "dset_density_desc" to "選擇緊湊或標準排版間距",
        "density_compact" to "緊湊",
        "density_standard" to "標準",
        "dset_font_scale" to "介面字級",
        "dset_font_scale_desc" to "調整桌面介面整體文字縮放比例",
        "dset_reduce_motion_desc" to "關閉頁面切換與卡片縮放動畫",
        "dset_remember_window" to "記憶視窗尺寸",
        "dset_remember_window_desc" to "下次啟動時還原上次的視窗寬高",
        "dset_port" to "伺服器埠號",
        "dset_port_desc" to "WebSocket 監聽埠號（預設 48071，重啟伺服器後生效）",
        "dset_listen_host" to "監聽網路介面",
        "dset_listen_host_desc" to "0.0.0.0 監聽全部網卡，或指定單一區網 IP",
        "dset_auto_start" to "啟動時自動開伺服器",
        "dset_auto_start_desc" to "開啟桌面戰情室時自動啟動伺服器",
        "dset_heartbeat" to "心跳間隔（秒）",
        "dset_heartbeat_desc" to "檢查手機連線存活的秒數間隔",
        "dset_telemetry_points" to "遙測保留點數",
        "dset_telemetry_points_desc" to "每台裝置保留的遙測幀上限（10–300）",
        "dset_logcat_lines" to "Logcat 緩衝行數",
        "dset_logcat_lines_desc" to "環形緩衝區保留的最大日誌行數（100–10000）",
        "dset_clipboard_sync" to "剪貼簿同步",
        "dset_clipboard_sync_desc" to "手機與電腦雙向同步複製的文字",
        "dset_hotkeys" to "全域快捷鍵",
        "dset_hotkeys_desc" to "啟用電腦快捷鍵與媒體鍵連動",
        "dset_scrcpy_path" to "scrcpy 執行檔路徑",
        "dset_scrcpy_path_desc" to "留空表示使用系統 PATH 中的 scrcpy",
        "dset_auto_update" to "自動檢查更新",
        "dset_auto_update_desc" to "啟動時自動檢查 GitHub Releases 新版本",
        "dset_update_channel" to "更新通道",
        "dset_update_channel_desc" to "選擇正式版或測試版預覽更新",
        "channel_stable" to "正式版",
        "channel_beta" to "測試版",
        "dset_regen_token" to "重新產生驗證 Token",
        "dset_regen_token_desc" to "警告：重新產生後，全部已配對手機皆須重新掃碼配對",
        "dset_regen_token_confirm" to "確定要重新產生 Token 嗎？舊 Token 將立即失效，所有手機須重新掃描配對 QR。",
        "dset_reset_defaults" to "還原預設設定",
        "dset_reset_defaults_desc" to "將桌面端設定全部恢復為出廠預設值",
        "dset_search_placeholder" to "搜尋設定項目…",

        // 關於與更新器（P5-07）
        "about_desc" to "跨裝置 Android 與 Windows 控制與即時遙測中樞。",
        "about_version" to "桌面安裝包版本：%s",
        "about_license" to "授權條款：GNU GPL-3.0",
        "about_github_btn" to "前往 GitHub 專案頁",
        "update_check_btn" to "檢查更新",
        "update_checking" to "正在檢查更新…",
        "update_up_to_date" to "目前已是最新版本。",
        "update_available" to "發現新版本：%s（具 SHA-256 校驗檔）",
        "update_manual_available" to "發現新版本 %s，但缺少 .sha256 校驗檔，請前往 Release 頁面手動下載。",
        "update_download_install" to "下載、校驗並安裝",
        "update_downloading" to "正在下載並校驗：%d%%",
        "update_checksum_failed" to "SHA-256 校驗不符！已基於 fail-closed 安全原則拒絕安裝。",
        "update_manual_download" to "前往 Release 頁面手動下載",
        "update_failed" to "更新失敗：%s",

        // 連線健康橫幅（P5-08）
        "dhealth_stopped_title" to "伺服器已停止",
        "dhealth_stopped_desc" to "請啟動本機伺服器，讓 Android 手機透過區網連線。",
        "dhealth_no_device_title" to "等待手機連線",
        "dhealth_no_device_desc" to "伺服器運作中，請使用同 Wi-Fi 下的 Android 手機掃描配對 QR。",
        "dhealth_firewall_title" to "未偵測區網位址或疑有防火牆阻擋",
        "dhealth_firewall_desc" to "請確認電腦已連上區網 Wi-Fi，並確認 Windows 防火牆已放行 TCP 48071。",
    )
}
