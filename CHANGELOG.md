# 更新日誌（Changelog）

本檔案遵循 [Keep a Changelog](https://keepachangelog.com/zh-TW/1.1.0/) 格式，版本號遵循 [Semantic Versioning](https://semver.org/)。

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
