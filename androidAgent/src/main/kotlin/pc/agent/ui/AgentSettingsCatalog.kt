package pc.agent.ui

/**
 * Android 設定頁分類目錄與關鍵字搜尋註冊表（G4，改寫自幻訊 SettingsCatalog / SettingsCategoryRegistry 模式）。
 */
enum class AgentSettingsCategoryId(val keywords: List<String>) {
    APPEARANCE(
        listOf(
            "語言", "language", "中文", "english", "主題", "theme", "dark", "light",
            "動態色彩", "dynamic", "字級", "字體", "font", "動畫", "motion", "圓角", "corner",
        ),
    ),
    CONNECTION(
        listOf(
            "裝置", "device", "遙測", "telemetry", "心跳", "heartbeat", "重連", "reconnect",
            "前景", "foreground", "背景", "電池", "battery", "省電", "xiaomi", "samsung", "oppo", "vivo",
        ),
    ),
    FEATURES(
        listOf(
            "剪貼簿", "clipboard", "藍牙", "bluetooth", "媒體鍵", "media", "音量", "volume",
            "無障礙", "accessibility", "通知", "notification", "震動", "haptic",
        ),
    ),
    UPDATES(
        listOf(
            "更新", "update", "通道", "channel", "stable", "beta", "診斷", "diagnostic",
            "token", "金鑰", "還原", "reset", "新手", "引導", "onboarding", "guide",
        ),
    ),
    ;

    fun matchesQuery(query: String, localizedTitle: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        if (localizedTitle.lowercase().contains(q)) return true
        return keywords.any { it.contains(q) }
    }
}
