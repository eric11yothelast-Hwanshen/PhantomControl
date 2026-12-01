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

## Roadmap

- **Phase 1**：核心骨幹（Shizuku UserService ＋ 多裝置 ＋ WS Server ＋ 基礎 shell）
- **Phase 2**：戰情室與高頻功能（遙測 UI、場景聯動、靜默安裝、Logcat 串流、剪貼簿、灰階）
- **Phase 3**：黑科技與 AI 閉環（MCP、檔案管理器、KeyMapper、虛擬副屏）

## 授權

GPL-3.0，詳見 [LICENSE](LICENSE)。

> ⚠️ 本專案以高權限操作 Android 系統，僅供個人自有裝置使用；使用 `appops`、`pm suspend` 等命令的風險由使用者自負。
