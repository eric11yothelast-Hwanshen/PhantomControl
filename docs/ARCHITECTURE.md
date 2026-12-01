# 幻控 PhantomControl — 系統架構設計

> 準據版本 v1.0（2026-12-01）。與 `docs/PROTOCOL.md`（通訊協議）、`docs/PHASES.md`（階段拆解）、`docs/MCP_TOOLS.md`（MCP 工具）共同構成完整規格。AI IDE 作業時以本文件為架構唯一準據。

## 1. 專案定位

PhantomControl 是跨裝置（Android + Windows）的系統級控制與硬體遙測中樞：

- 現有單機版 Shizuku 工具一次只能管一台，幻控做多裝置並行協同（獨立 deviceId 與能力清單）。
- 現有 HTTP 輪詢腳本延遲高，幻控用 WebSocket 雙向長連線達到毫秒級命令往返與串流輸出。
- 傳統 ADB 工作流每次指令開新 shell 進程，幻控以 Shizuku UserService 常駐高權限進程（UID 2000），整合 AndroidHiddenApiBypass 呼叫系統隱藏 API。
- 現有工具無 AI 閉環，幻控在 Windows 端內建 MCP Server，讓 OpenCode / Antigravity 直接操控真機。

## 2. 技術選型（定案）

| 層 | 技術 | 決策理由 |
| --- | --- | --- |
| Android 端 | Kotlin、Jetpack Compose、Material 3 | 既有技能棧 |
| Android 底層權限 | `rikka.shizuku:api` + `provider`（bindUserService）、AndroidHiddenApiBypass 6.x（org.lsposed.hiddenapibypass） | 常駐高權限獨立進程，避免每指令開新 shell |
| 通訊層 | WebSocket（Ktor Server/Client）、JSON（kotlinx.serialization） | 雙向長連線、串流、斷線重連 |
| Windows 端 | **Compose Multiplatform Desktop** | 見下方比較 |
| CLI | Clikt | 與 GUI 共用 desktop:core |
| MCP | 社群 Kotlin MCP SDK（stdio），fallback：手寫 JSON-RPC stdio loop | 與 GUI/CLI 同 JVM 進程共用 Core |

### Compose Desktop vs Tauri v2（評估紀錄）

| 面向 | Compose Desktop | Tauri v2 |
| --- | --- | --- |
| 協議共用 | KMP shared 模組兩端共用同一份定義 | 協議需在 TS/Rust 重寫，易漂移 |
| MCP Server | 與 GUI、CLI 同 JVM 進程共用設備連線狀態 | 需 Rust 側實作，維護成本高 |
| 維護 | 既有深厚 Kotlin/Compose 經驗 | 無 Rust 經驗 |
| 體積 | 較大（JVM） | 較小 |

**結論**：Compose Desktop。安裝包體積是可接受代價；關鍵是單一 JVM 進程同時承載 GUI、CLI、MCP 並共用同一份 Kotlin Core 與協議模型。

## 3. 系統架構

### 3.1 元件圖

```
┌── Android 裝置（可多台併發）──────────────┐
│ androidAgent（App 進程）                   │
│  ├ Compose UI：連線狀態、權限引導、狀態列  │
│  ├ WS Client：hello/心跳/命令收發          │
│  └ AIDL Client ──bindUserService──┐       │
│                                   ▼       │
│ agentService（ShizukuUserService，UID 2000）│
│  ├ ShellExecutor：常駐 shell 進程            │
│  ├ AppOps / pm / am / wm / settings 封裝   │
│  ├ TelemetryCollector（1s tick）           │
│  └ HiddenApiBypass：Clipboard / Display 等 │
└──────────────────────────────────────────┘
              ▲ WSS + Token（心跳 5s）
┌─────────────┴─ Windows 端（單一 JVM 進程）─┐
│ desktop:core（唯一事實來源）                │
│  ├ DeviceManager：deviceId → 連線/能力     │
│  ├ CommandRouter：cmd 註冊表派發            │
│  ├ TelemetryStore：環形緩衝（60s/5min 兩層）│
│  └ SceneEngine：遊戲/開發/專注模式          │
│ ├ desktop:app 戰情室（Compose Desktop）     │
│ ├ desktop:cli（Clikt）                     │
│ ├ desktop:mcp-server（stdio）              │
│ └ Ktor WS Server（僅監聽 LAN/Tailscale）   │
└──────────────────────────────────────────┘
              ▲ stdio JSON-RPC
     OpenCode / Antigravity（AI Agent）
```

### 3.2 進程與拓撲

- **Android**：兩個進程。App 進程負責 UI 與 WS 連線；UserService 進程持有 shell 權限，兩者以 AIDL（`IPhantomAgentService`）溝通。UserService 需以 Shizuku bindUserService 啟動，宣告 `android.permission.INTERACT_ACROSS_USERS_FULL` 等由 Shizuku 授予的權限。
- **拓撲方向**：Windows 是 WS **Server**，Android 主動連出（裝置多在 NAT 內）。手機與平板各為一個連線，以 `deviceId` 區分；同一 WS 連線上所有幀都攜帶 `deviceId`。
- **心跳**：Server 每 5 秒 ping；15 秒未獲 pong 判離線。Agent 斷線以指數退避重連（1s→2s→…→30s 上限），重連後重新 hello。

### 3.3 模組分層原則

1. `shared`：只有純資料模型與常數（commonMain，KMP）。
2. `agentService`：系統互動的唯一入口；所有命令實作都在這裡，輸出可序列化結果。
3. `androidAgent`：UI 與網路；禁止直接 exec 系統命令。
4. `desktop:core`：純 Kotlin（不含 Compose）；GUI/CLI/MCP 三介面只做薄殼。
5. 介面層不得繞過 core 直接碰 WS 連線內部狀態。

## 4. 十大功能模組實作路線

| # | 模組 | 實作路線 | 可行性備註 |
| --- | --- | --- | --- |
| 1 | 硬體遙測儀表板 | CPU：`/sys/devices/system/cpu/cpu*/cpufreq/scaling_cur_freq`；電池：dumpsys batterystats + BatteryManager；GPU：vendor 節點適配表 | GPU 節點各 SoC 不同，讀不到降級顯示 N/A |
| 2 | 一鍵場景聯動 | 鎖 4G：`settings put global preferred_network_mode`（OEM fallback 矩陣）；凍結：`pm suspend`；DND：`cmd notification set_dnd on`；Windows 偵測前景進程（工作集名單比對）自動觸發 | 5G/4G 鎖定各 OEM 差異大，UI 必須回報是否生效 |
| 3 | 零喚醒維護 | 靜默安裝：`pm install -r -g -t`（streaming）；清快取：`pm trim-caches`；顯示：`wm size/density/refresh-rate` | 熄屏可達成；禁用 `pm clear`（會清資料） |
| 4 | AI 除錯閉環 | APK 分塊推送→安裝→`am start -n pkg/activity`→`logcat -v time` 串流，Crash/Exception 高亮 | 無特殊風險 |
| 5 | 虛擬副屏 | **Tier A（Phase 3）**：Windows bundle scrcpy，引導 adb（無線偵錯或 USB）後 `scrcpy --new-display=1920x1080 --start-app=<pkg>` 獨立視窗。**Tier B（後續迭代）**：agent 自建 VirtualDisplay + scrcpy-server，視訊走 WS 隧道 | scrcpy 3.0+ 已原生支援虛擬顯示；Tier B 需 FFmpeg 解碼成本高 |
| 6 | 喚醒鎖獵殺 | `dumpsys meminfo --checkin`、`dumpsys power`、`/proc/wake_locks`；一鍵 `am force-stop` 或 `appops set <pkg> RUN_IN_BACKGROUND ignore` | 部分 wakelock 資訊隨版本受限，UI 標示資料可得性 |
| 7 | 剪貼簿與私有目錄 | 系統級監聽：shell 身分 `addPrimaryClipChangedListener`；`/Android/data`、`/Android/obb`：shell ls/dd 串流 | shell(UID 2000) 不受 Android 10+ 限制；路徑硬限制防穿越；截圖走 `screencap` |
| 8 | 跨端 KeyMapper | 手機→Windows：藍牙鍵 MEDIA_BUTTON broadcast（免無障礙）；音量鍵組合需 AccessibilityService（設計為**可選**）。Windows→手機：`input keyevent` | 唯一可能需無障礙的部分，未開啟時僅支援藍牙鍵方向 |
| 9 | 灰階專注 | `settings put secure accessibility_display_daltonizer_enabled 1` + `accessibility_display_daltonizer 0`；白名單：前景 App 輪詢（dumpsys activity）於前景時暫時還原 | shell 可寫 secure settings；計時器在 Windows core |
| 10 | MCP Server | 桌面 stdio server，複用 desktop:core；工具見 docs/MCP_TOOLS.md | Kotlin SDK 社群維護；不穩定時 fallback 手寫 stdio JSON-RPC |

## 5. 安全模型

1. Token：32 bytes 隨機、常數時間比對；僅監聽 LAN/Tailscale 綁定介面。
2. WS 升級後第一幀必為 `agent.hello`；未驗證前不處理任何幀；失敗以 close code 4401 斷開。
3. 命令白名單：`cmd.request` 僅接受 shared 註冊表內命令。
4. `files.*` 路徑硬限制在 `/sdcard/Android/{data,obb}` 前綴內（防穿越）。
5. Windows 端 PowerShell 巨集僅接受預先定義的腳本別名；MCP 不暴露任意 PowerShell 執行。

## 6. 風險與降級策略

| 風險 | 降級策略 |
| --- | --- |
| OEM 4G 鎖定失敗 | 場景回報實際網路類型，失敗時 UI 黃標提醒 |
| GPU 節點不可讀 | 顯示 N/A，不阻斷其他遙測 |
| AccessibilityService 被拒 | KeyMapper 藍牙鍵模式仍可用 |
| scrcpy 連不上（無線偵錯未開） | 引導使用者開啟開發人員選項；USB 模式保底 |
| Kotlin MCP SDK 不穩定 | 手寫 stdio JSON-RPC（協議薄，風險低） |
