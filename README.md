# 幻控 PhantomControl

> 跨裝置（Android + Windows）系統級控制與硬體遙測中樞
> Kotlin ＋ Jetpack Compose ＋ Shizuku ＋ Compose Multiplatform Desktop ＋ MCP

PhantomControl 解決現有工具（單機 Shizuku 工具、高延遲 HTTP 輪詢腳本）無法多機協同、延遲高、缺乏現代化桌機介面與 AI 自動化閉環的痛點。

## 核心能力

- **多節點管理**：同時掛載多台 Android 裝置（手機＋平板），獨立 `deviceId` 與能力清單
- **即時遙測**：每秒推送 CPU/GPU 各核心頻率、電池溫度、充放電電流、RAM、網路狀態
- **一鍵場景聯動**：遊戲/開發模式自動鎖 4G、凍結耗電 App、勿擾；結束一鍵恢復
- **零喚醒維護**：熄屏靜默安裝 APK、清快取、動態改解析度/DPI/更新率
- **AI 除錯閉環**：編譯後自動推播安裝、啟動 Activity、Crash/Exception 即時串流
- **虛擬副屏**：虛擬顯示器單 App 串流投射到 Windows 桌面（scrcpy）
- **喚醒鎖獵殺**：系統級偷跑進程與 wakelock 抓取、一鍵 Force-Stop / AppOps 剝權
- **無感穿透**：系統級剪貼簿雙向同步、`/Android/data` 與 `/Android/obb` 檔案管理
- **跨端巨集**：手機實體鍵/藍牙鍵觸發 Windows 動作；Windows 熱鍵控制手機
- **灰階專注**：番茄鐘開啟時手機/平板自動黑白化，白名單 App 自動暫時恢復彩色
- **MCP Server**：內建 Model Context Protocol 介面，讓 AI Agent 直接操控真機

## 架構總覽

```
┌─────────────────────┐   WSS + Token    ┌──────────────────────────┐
│ Android Agent (Kotlin)│◄────(5s 心跳)────►│ Windows Server (Compose  │
│ ├ App 進程: UI + WS   │                  │  Desktop, 單一 JVM 進程) │
│ └ ShizukuUserService  │                  │ ├ desktop:core 核心      │
│   (UID 2000, AIDL)    │                  │ ├ 戰情室 GUI             │
└─────────────────────┘                  │ ├ CLI                    │
       （可多台併發）                     │ └ MCP Server (stdio)     │
                                         └──────────────────────────┘
                                                    ▲ stdio JSON-RPC
                                            OpenCode / Antigravity
```

## 倉庫結構

- `shared/`：KMP 協議模型（Envelope、payload、命令註冊表、JSON Schema）
- `androidAgent/`：Android App（Compose UI、WS client、AIDL client）
- `agentService/`：Shizuku UserService（高權限 AIDL 實作）
- `desktop/core`：設備管理、命令路由、遙測、場景引擎
- `desktop/app` `desktop/cli` `desktop/mcp-server`：三個介面進入點
- `docs/`：[ARCHITECTURE](docs/ARCHITECTURE.md)｜[PROTOCOL](docs/PROTOCOL.md)｜[MCP_TOOLS](docs/MCP_TOOLS.md)｜[PHASES](docs/PHASES.md)

## 環境需求

- Android：Android 10+（API 29）、已安裝並啟用 [Shizuku](https://shizuku.rikka.app/)
- Windows：Windows 10/11 x64，JDK 17+（Gradle）
- 網路：LAN 或 Tailscale 虛擬內網

## 開發者建置與實機接線

### 1. 建置全倉庫與產出 APK

```bash
./gradlew build
./gradlew :androidAgent:assembleDebug
```

Debug APK 位於 `androidAgent/build/outputs/apk/debug/androidAgent-debug.apk`，可透過 `adb install -r` 安裝至手機或平板。

### 2. 安裝並啟動 Shizuku（含無線啟動方式）

1. 在 Android 裝置安裝 [Shizuku](https://shizuku.rikka.app/)。
2. 透過**無線偵錯**（Android 11+）直接在 Shizuku App 內配對啟動，或以 USB／無線 ADB 執行下列指令啟動 Shizuku 服務：

```bash
adb shell sh /storage/emulated/0/Android/data/moe.shizuku.privileged.api/start.sh
```

3. 開啟「幻控 Agent」App，確認首頁 Shizuku 卡片顯示「已授權並就緒」；若尚未授權，點選「啟動／授權 Shizuku」完成授權。

### 3. 啟動桌面伺服器並取得 Token

```bash
./gradlew :desktop:app:run
```

- 首次啟動會在 `~/.phantomcontrol/token` 自動生成 64 字元隨機 Token，並在 `~/.phantomcontrol/config.json` 建立預設設定（`{"port":48071,"listenHost":"0.0.0.0"}`，建議於正式環境改為 LAN 或 Tailscale 網卡位址）。
- 桌面視窗會即時顯示 Token、監聽埠位與已連線裝置清單。

### 4. Android Agent 填入連線設定

在「幻控 Agent」App 的「連線設定」區填入：

- **Server Host**：Windows 主機的 LAN 或 Tailscale IP
- **埠位**：`48071`（與桌面端一致）
- **驗證 Token**：貼上桌面視窗顯示的 Token（或執行 `pc token` 查詢）

點選「儲存並連線」，狀態變為「已連線」即完成註冊；若網路中斷，內建 `ConnectionWatchdog` 會自動以指數退避（1s → 30s 上限）重連並恢復命令能力。

### 5. 以 CLI 驗證實機指令

```bash
# 顯示 Token 與埠位
./gradlew :desktop:cli:run --args="token"

# 列出已上線裝置
./gradlew :desktop:cli:run --args="devices"

# 對指定裝置執行 shell 指令（將 <deviceId> 替換為上一步顯示的 ID）
./gradlew :desktop:cli:run --args="shell <deviceId> dumpsys battery"
```

## Roadmap

- **Phase 1**：核心骨幹（Shizuku UserService ＋ 多裝置 ＋ WS Server ＋ 基礎 shell）
- **Phase 2**：戰情室與高頻功能（遙測 UI、場景聯動、靜默安裝、Logcat 串流、剪貼簿、灰階）
- **Phase 3**：黑科技與 AI 閉環（MCP、檔案管理器、KeyMapper、虛擬副屏）

## 授權

GPL-3.0，詳見 [LICENSE](LICENSE)。

> ⚠️ 本專案以高權限操作 Android 系統，僅供個人自有裝置使用；使用 `appops`、`pm suspend` 等命令的風險由使用者自負。
