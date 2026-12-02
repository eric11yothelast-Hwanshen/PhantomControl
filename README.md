# 幻控 PhantomControl

> 跨裝置（Android + Windows）系統級控制與硬體遙測中樞
> Kotlin ＋ Jetpack Compose ＋ Shizuku ＋ Compose Multiplatform Desktop ＋ MCP

PhantomControl 解決現有工具（單機 Shizuku 工具、高延遲 HTTP 輪詢腳本）無法多機協同、延遲高、缺乏現代化桌機介面與 AI 自動化閉環的痛點。

## 核心能力

- **一秒配對與自動探索**：桌面端顯示本機區網 IP 與配對 QR、JmDNS 區網廣播；Android 端掃碼即連或一鍵自動搜尋電腦，內建連線健康橫幅與錯誤診斷
- **多節點管理**：同時掛載多台 Android 裝置（手機＋平板），獨立 `deviceId` 與能力清單
- **即時遙測**：推送 CPU/GPU 各核心頻率、電池溫度、充放電電流、RAM、網路狀態，支援單機 300 筆環形歷史與熄屏 3× 省電模式
- **一鍵場景聯動**：遊戲/開發模式自動鎖 4G、凍結耗電 App、勿擾；結束一鍵恢復
- **零喚醒維護**：熄屏靜默安裝 APK、清快取、動態改解析度/DPI/更新率（支援快照還原）
- **AI 除錯閉環**：編譯後自動推播安裝、啟動 Activity、Shizuku 高權限 Logcat 即時串流
- **虛擬副屏**：虛擬顯示器單 App 串流投射到 Windows 桌面（scrcpy）
- **喚醒鎖獵殺**：系統級偷跑進程與 wakelock 抓取、一鍵 Force-Stop / AppOps 剝權
- **無感穿透**：系統級剪貼簿雙向同步、`/Android/data` 與 `/Android/obb` 檔案管理
- **跨端巨集**：手機實體鍵/藍牙鍵觸發 Windows 動作；Windows 熱鍵控制手機
- **灰階專注**：番茄鐘開啟時手機/平板自動黑白化，白名單 App 自動暫時恢復彩色
- **雙端設定與程式內更新**：各 20+ 項設定（支援分類收合與搜尋）、英文／繁體中文即時熱切換、Android `connectedDevice` 前景保活、GitHub Releases 程式內更新（fail-closed SHA-256 校驗）
- **全廠牌無 GMS 支援**：零 Google Play Services 依賴，內建 4 步驟新手引導與小米／Samsung／OPPO／vivo 受限設定與省電保活指引
- **MCP Server**：內建 Model Context Protocol 介面（經由 loopback 閘道與桌面 GUI 共存），讓 AI Agent 直接操控真機

## 架構總覽

```
┌─────────────────────┐   WSS + Token    ┌──────────────────────────┐
│ Android Agent (Kotlin)│◄────(5s 心跳)────►│ Windows Server (Compose  │
│ ├ App 進程: UI + WS   │   + mDNS / QR    │  Desktop, 單一 JVM 進程) │
│ └ ShizukuUserService  │                  │ ├ desktop:core 核心      │
│   (UID 2000, AIDL)    │                  │ ├ 戰情室 GUI             │
└─────────────────────┘                  │ ├ CLI                    │
       （可多台併發）                     │ └ MCP Server (stdio→HTTP)│
                                         └──────────────────────────┘
                                                    ▲ stdio JSON-RPC
                                            OpenCode / Antigravity
```

## 倉庫結構

- `shared/`：KMP 協議模型（Envelope、payload、命令註冊表、JSON Schema）
- `androidAgent/`：Android App（Compose UI、WS client、AIDL client、NSD/QR、前景服務、更新器）
- `agentService/`：Shizuku UserService（高權限 AIDL 實作）
- `desktop/core`：設備管理、命令路由、遙測、場景引擎、mDNS 廣播、更新器
- `desktop/app` `desktop/cli` `desktop/mcp-server`：三個介面進入點
- `docs/`：[ARCHITECTURE](docs/ARCHITECTURE.md)｜[PROTOCOL](docs/PROTOCOL.md)｜[MCP_TOOLS](docs/MCP_TOOLS.md)｜[PHASES](docs/PHASES.md)

## 環境需求

- Android：Android 10+（API 29）、已安裝並啟用 [Shizuku](https://shizuku.rikka.app/)（零 GMS 依賴，全廠牌皆可使用）
- Windows：Windows 10/11 x64（使用 Release 安裝檔免額外安裝 JDK；開發建置需 JDK 17+）
- 網路：LAN Wi-Fi 或 Tailscale 虛擬內網

## 下載與安裝

前往 [GitHub Releases](https://github.com/eric11yothelast-Hwanshen/PhantomControl/releases) 下載對應版本資產（皆附同名 `.sha256` 校驗檔）：

| 資產檔名 | 說明 |
| --- | --- |
| `app-release.apk`（含 `.sha256`） | Android 正式簽章版（推薦安裝，以固定發佈金鑰簽章） |
| `app-debug.apk`（含 `.sha256`） | Android Debug 簽章版（供開發與除錯使用） |
| `PhantomControl-Setup-<版本>.exe`（含 `.sha256`） | Windows x64 桌面端單一安裝檔（Inno Setup，內含 JRE 並自動設定 TCP 48071 防火牆放行） |

### 安裝與快速連線

1. **安裝桌面端**：執行 `PhantomControl-Setup-<版本>.exe`，安裝程式會自動放行 Windows 防火牆 TCP 48071 埠；開啟後頂欄將顯示本機區網 IP 與「顯示配對 QR」按鈕。
2. **安裝 Android 端**：安裝 `app-release.apk`（release → release 可直接覆蓋升級並保留設定；debug ↔ release 簽章不同須先解除安裝舊版）。
3. **完成新手引導與 Shizuku 授權**：首次開啟 Android App 會顯示 4 步驟新手引導（含各手機廠牌「受限設定」指引），安裝並啟動 [Shizuku](https://shizuku.rikka.app/) 後完成授權。
4. **一秒配對連線**：點選桌面端「顯示配對 QR」，於 Android 端點「掃描 QR 配對」即可自動填入 IP、埠位與 Token 並連線；或使用「自動搜尋電腦」透過 mDNS 探索區網內的電腦。
5. **程式內更新**：後續版本可直接於雙端「關於」頁點選「檢查更新」，下載並經 SHA-256 校驗後安裝。

## 疑難排解

- **連不到電腦／防火牆阻擋**：
  - 請確認手機與電腦在同一個區網 Wi-Fi（未開啟路由器 AP 隔離）。
  - 若未使用安裝檔安裝桌面端，可於桌面端「設定」或「顯示配對 QR」對話框複製 `netsh advfirewall` 指令，以系統管理員身分執行放行 TCP 48071 埠。
- **Android 13+ 無法授權 Shizuku 或無障礙（受限設定）**：
  - **小米 / HyperOS**：應用程式資訊 → ⋮ →「允許受限設定」，等待 10 秒高敏感警告倒數結束後勾選確認。
  - **Samsung One UI 6.1.1+**：先至 設定 → 安全性與隱私權 → 暫時關閉「自動封鎖程式 (Auto Blocker)」，再到應用程式資訊允許受限設定。
  - **OPPO / ColorOS、vivo / OriginOS**：於應用程式資訊右上角 ⋮ 或頁面底部／權限頁開啟「允許受限設定」。
- **QR 掃碼失敗**：
  - 請先允許相機權限；若掃描非幻控 QR 或版本不符，畫面會顯示明確提示而不會套用錯誤設定。
- **背景連線中斷／省電策略殺背景**：
  - 至 Android 端「設定 → 連線與背景運作」開啟「背景保持連線前景服務」（採用 `connectedDevice` 類型，不受 Android 15 `dataSync` 6 小時上限限制），並依各廠牌設定電池「無限制」／「永不休眠」／「允許背景運作」。
  - 若關閉前景服務，預設啟用的「熄屏省電模式」會在螢幕關閉時自動將遙測間隔放大 3 倍以節省電量。

## 版本紀錄

- **v0.2.0（2026-12-02）**：實測迭代大更新——QR 快速配對、mDNS 自動探索、雙端專屬圖標、英文／繁中熱切換、雙端 UI 大改、各 20+ 項設定頁、前景服務保活、雙端程式內更新（SHA-256 fail-closed）、新手引導與四廠牌分流、熄屏 3× 省電與全功能健檢修復，詳見 [CHANGELOG.md](CHANGELOG.md)。
- **v0.1.1（2026-12-02）**：發佈管線修正與穩定化，詳見 [CHANGELOG.md](CHANGELOG.md)。
- **v0.1.0（2026-12-02）**：首版測試版（Pre-release），涵蓋 Phase 1~3 全功能與發佈管線，詳見 [CHANGELOG.md](CHANGELOG.md)。

## 開發者建置與 CLI 驗證

```bash
# 全倉庫建置與測試
./gradlew build

# 產出 Android Debug APK
./gradlew :androidAgent:assembleDebug

# 啟動桌面戰情室
./gradlew :desktop:app:run

# CLI 工具
./gradlew :desktop:cli:run --args="token"
./gradlew :desktop:cli:run --args="devices"
./gradlew :desktop:cli:run --args="shell <deviceId> dumpsys battery"
```

## Roadmap

- **Phase 1**：核心骨幹（Shizuku UserService ＋ 多裝置 ＋ WS Server ＋ 基礎 shell）
- **Phase 2**：戰情室與高頻功能（遙測 UI、場景聯動、靜默安裝、Logcat 串流、剪貼簿、灰階）
- **Phase 3**：黑科技與 AI 閉環（MCP、檔案管理器、KeyMapper、虛擬副屏）
- **Phase 5 (v0.2.0)**：實測體驗全面打磨（QR/mDNS 零痛點連線、i18n、UI 大改、雙端設定與更新器、新手引導與 OEM 省電相容）

## 授權

GPL-3.0，詳見 [LICENSE](LICENSE)。

> ⚠️ 本專案以高權限操作 Android 系統，僅供個人自有裝置使用；使用 `appops`、`pm suspend` 等命令的風險由使用者自負。
