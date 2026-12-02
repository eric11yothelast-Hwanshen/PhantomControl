# 更新日誌（Changelog）

本檔案遵循 [Keep a Changelog](https://keepachangelog.com/zh-TW/1.1.0/) 格式，版本號遵循 [Semantic Versioning](https://semver.org/)。

## [0.2.0] - 2026-12-02

### Added

- **連線快速配對與區網自動探索（P5-01）**
  - 桌面端頂欄即時顯示本機 LAN IPv4、伺服器名稱與已連線裝置數，並新增「顯示配對 QR」對話框（含防火牆 `netsh` 指令一鍵複製）。
  - 桌面端啟動時透過 JmDNS 廣播 `_phantomcontrol._tcp.`（TXT 僅含 `v=1` 與 `name`，嚴禁含 Token）；Android 端新增「自動搜尋電腦」（NSD，10 秒逾時）與「掃描 QR 配對」一秒填入位址、埠位與 Token。
  - Windows Inno Setup 安裝檔自動新增／解除安裝時移除 TCP 48071 防火牆規則；Android 端新增 `NetworkCallback` 偵測 Wi-Fi 切換並即時喚醒重連與錯誤分流診斷。
- **專屬應用程式圖標（P5-02）**
  - 新增 Android Adaptive Icon（前景／背景／Android 13 Monochrome 主題圖示）與多解析度 Windows `.ico`（256/128/64/48/32/16），同步套用於桌面視窗、工作列與 Inno Setup 安裝檔。
- **雙端多語系與熱切換（P5-04）**
  - Android 端建立英文基底（`values/strings.xml`）與繁體中文（`values-zh-rTW/strings.xml`）資源層，支援系統／繁中／英文三態切換（API 33+ `LocaleManager`、API 29–32 設定重載）。
  - 桌面端建立 `DesktopStrings` 即時熱切換資源層，雙端核心術語 1:1 對齊並採台灣用語。
- **雙端完整設定頁與背景保活前景服務（P5-06）**
  - Android 端新增 22+ 項設定（外觀與語言、連線與背景運作、功能與輸入、更新與診斷），並新增 `connectedDevice` 類型前景服務（避開 Android 15 `dataSync` 6 小時上限），支援背景穩定維持連線。
  - 桌面端新增 20+ 項設定（支援分類收合、關鍵字搜尋、即時遙測／Logcat 環形緩衝上限調整、視窗尺寸記憶、Token 重新產生確認與一鍵複製防火牆指令）。
- **雙端關於頁與程式內更新器（P5-07）**
  - Android 與桌面端新增「關於」頁，支援從 GitHub Releases 檢查更新（Stable / Beta 通道分流）、下載進度顯示與 **fail-closed SHA-256 校驗**（缺少或校驗不符一律拒絕安裝並降級手動下載）；Android 端支援 `FileProvider` 安裝與未知來源權限引導，桌面端支援 `/CLOSEAPPLICATIONS` 獨立啟動安裝器。
  - `release.yml` 自動為 `app-release.apk`、`app-debug.apk` 與 `PhantomControl-Setup-<版本>.exe` 產出並附掛 `.sha256` 校驗檔。
- **新手引導、連線健康橫幅與通知節流（P5-08）**
  - Android 端首次啟動顯示 4 步驟新手引導（含小米 10 秒高敏感倒數、Samsung Auto Blocker、OPPO／vivo 受限設定四廠牌分流，支援略過與設定頁重看）。
  - 雙端新增置頂連線健康橫幅（斷線／重連中／防火牆疑慮即時提示）；Android 端新增斷線通知 24 小時節流去重與設定頁關鍵字搜尋。
- **熄屏省電與效能／OEM 相容收斂（P5-09）**
  - Android 端新增「熄屏省電模式」（預設開啟）：前景服務關閉且螢幕熄滅時，自動將遙測／心跳間隔放大為 3 倍。
  - 強化 mDNS 探索「用完即停」（選取電腦、背景化 `onStop()`、逾時或首次發現皆立即釋放 NSD listener 與 `MulticastLock`）；完成零 GMS 依賴與四大廠牌＋Pixel 自檢。

### Changed

- **雙端介面視覺與互動全面改版（P5-05）**
  - Android 端全面採用 `enableEdgeToEdge()` ＋ `WindowInsets.safeDrawing` 避開瀏海與導覽列，重構為「儀表板／設定／關於」三頁籤底部導覽與可展開 Shizuku 引導。
  - 桌面端移除頂欄重複標題與 `take(2)` 假圖示，全面改用 `material-icons-extended` 真實語意圖示與每頁簡介橫幅，並修正儀表板 CPU 最大頻率顯示為 `0 MHz` 之問題。
  - 統一雙端設計規格（16dp 卡片圓角、12dp 區段間距、draw-phase `graphicsLayer` 按壓縮放、`reduceMotion` 減少動畫開關、深／淺色與 Android 12+ 動態色彩）。

### Fixed

- **全功能健檢與遺留修復（P5-03）**
  - `LogcatSessionManager` 改用 `Shizuku.newProcess` 取代一般進程 `ProcessBuilder`，確保高權限日誌擷取。
  - 顯示維護 `wm size`／`wm density` 還原改為回寫變更前快照，不再誤用 `wm reset`。
  - `desktop:mcp-server` 改為透過 loopback HTTP 閘道連線已啟動的桌面 `PcServer`，徹底解決埠位衝突並統一本地 API 權限保護。
  - `TelemetryStore`（單機 300 筆上限）與 `LogcatBuffer`（預設 2000 行上限）全面套用環形上限；強化 `ShizukuController` binder 斷線清理重綁與 `PcWiring.start()` 冪等性。

### 測試與驗證狀態

- 自動化測試：202 tests（0 failed / 0 errors / 0 skipped）。
- `release.yml` 乾跑驗證（`publish=false`）：`desktop`（Windows 安裝檔＋`.sha256`）與 `android`（Debug/Release APK 簽章驗證＋`.sha256`）皆綠燈通過。

## [0.1.1] - 2026-12-02

### Fixed

- **發佈管線修復與乾跑支援**
  - 放寬 `release.yml` 的 `apksigner` 紅線驗證條件為 `certificate DN:`，相容新版 Android build-tools 憑證輸出格式（同時保留 `CN=Android Debug` 拒絕條件）。
  - 修正 Windows 桌面端打包失敗問題：將 `desktop/app/build.gradle.kts` 的 `description` 改為純 ASCII 字串（移除 CJK 與 em dash），避免 `jpackage.exe` 於 Windows 預設字碼頁環境下讀取參數檔失敗（exit code 1）。
  - 新增 `release.yml` 的 `workflow_dispatch` 乾跑模式（`version` 與 `publish` 參數，預設僅建置與上傳 artifacts、不建立 Release）。

## [0.1.0] - 2026-12-02

### Added

- **核心骨幹與多裝置架構（Phase 1）**
  - 建立 KMP 共享協議模組（`shared/`，PROTOCOL_REGISTRY_VERSION=12）與 JSON Schema 單一準據。
  - 實作 `agentService` Shizuku UserService（UID 2000，AIDL）與 `androidAgent` 裝置識別、Shizuku 權限狀態引導 UI。
  - 實作 `desktop:core` WebSocket Server（Token 驗證、5 秒心跳、`ConnectionWatchdog` 指數退避自動重連）與 Clikt CLI（`token`、`devices`、`shell`）。
- **即時遙測與雙機儀表板（Phase 2）**
  - 每秒採集並推送 CPU 各核頻率、RAM、電池溫度／電流與網路狀態（含 GPU 適配表與 N/A 降級）。
  - 桌面端雙機戰情室儀表板，支援多裝置卡片、60 秒即時窗與 5 分鐘趨勢窗折線圖。
- **場景引擎與一鍵聯動**
  - 支援鎖 4G、勿擾模式（DND）、耗電 App 凍結清單與快照還原，並透過 Windows 前景進程偵測（遊戲／IDE）自動觸發。
- **AppOps 與 Force-Stop 面板**
  - 解析 `dumpsys meminfo` 依 RSS 排序記憶體大戶，支援 Force-Stop 與 AppOps 剝權／還原循環。
- **APK 串流熄屏靜默安裝與顯示維護**
  - 分塊串流傳輸 APK 並以 SHA-256 校驗（不符即拒裝），支援熄屏靜默安裝（`pm install -r -g`）、`pm trim-caches` 與 `wm size/density/refresh-rate` 設定及還原。
- **Logcat 即時串流**
  - 訂閱制即時日誌串流、5000 行環形緩衝、層級／關鍵字過濾與 Crash／Exception 紅色高亮。
- **系統級剪貼簿雙向同步**
  - 透過 Shizuku Shell 身分監聽剪貼簿變更，支援 Android ↔ Windows 雙向同步與 300ms 回聲抑制。
- **灰階專注聯動**
  - 內建番茄鐘（25/5）專注狀態機，連動 `daltonizer` 灰階切換、白名單前景 App 暫時恢復彩色，結束自動還原快照。
- **MCP Server（Phase 3）**
  - 實作 stdio JSON-RPC MCP Server，提供六大工具薄殼（一律呼叫 `desktop:core`）並新增 `ui.hierarchy` 協議支援。
- **`/Android/data` 與 `/Android/obb` 檔案管理器**
  - 支援分塊列舉、下載、上傳與刪除，具備路徑硬限制與防路徑穿越／`rm -rf` 安全防護。
- **跨端 KeyMapper 巨集**
  - 支援藍牙媒體鍵廣播、可選無障礙服務音量鍵組合、Windows 熱鍵與 PowerShell 白名單動作庫。
- **虛擬副屏單 App 串流（scrcpy Tier A）**
  - 整合 scrcpy 3.0+ 獨立視窗單 App 投射流程與 ADB（USB／無線偵錯）連線引導。
- **喚醒鎖獵殺 v2**
  - 深度解析 `dumpsys power` 異常喚醒鎖，提供一鍵 AppOps 剝權／還原與剝權前後喚醒次數量化對比。
- **發佈管線**
  - 新增 GitHub Actions Release workflow，tag push 自動建置 `app-debug.apk`、`app-release.apk`（固定發佈金鑰簽章＋`apksigner` 驗證）與 Windows Inno Setup 安裝檔 `PhantomControl-Setup-0.1.0.exe`。

### 測試與驗證狀態

- 自動化測試：157 tests（0 fail）。
- **實機驗證待測項（Pre-release 誠實標註）**：本版為首個測試版，以下項目待使用者以本 Release 成品於實機環境驗證：
  - AI 除錯閉環（MCP 推播安裝 APK → 啟動 Activity → 讀取 Crash log）
  - `/Android/data` 與 `/Android/obb` 私有目錄實機讀寫
  - 藍牙媒體鍵跨端觸發 Windows 動作
  - scrcpy 3.0+ 虛擬副屏單 App 投射
  - 喚醒鎖獵殺 v2 剝權前後喚醒次數對比
