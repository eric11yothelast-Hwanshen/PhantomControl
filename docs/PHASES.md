# 幻控 PhantomControl — 階段拆解（Phase 1 ~ 3）

> 準據版本 v1.0。issue 編號慣例：`P{phase}-{seq}`。每個 issue 在 GitHub 對應 [P*] 標題；本文件為範圍與驗收定義。

## Phase 1：核心骨幹

**里程碑定義**：兩台 Android 裝置同時上線，從 Windows CLI 對指定裝置執行 shell 指令，完整往返（含 WS 序列化）在 30ms 內；斷網 10 秒恢復後自動重連。

| Issue | 標題 | 範圍 | 驗收 |
| --- | --- | --- | --- |
| P1-01 | Gradle 多模組腳手架與 shared 協議模型 | settings/build、version catalog、`shared`（Envelope 全型別、命令註冊表常數、JSON Schema 放入 resources）、CI 兩條 workflow | `./gradlew build` 綠；shared 在 android+jvm targets 皆可編譯 |
| P1-02 | agentService：Shizuku UserService | `IPhantomAgentService.aidl`、bindUserService、常駐 shell 進程、`shell.exec` 實作（exitCode/stdout/stderr/timeout） | Shizuku 授權後 bind 成功；exec `echo` 與 `dumpsys battery` 回傳正確 |
| P1-03 | androidAgent 裝置識別與註冊 UI | deviceId UUID 持久化、deviceInfo（型號/版本/螢幕/平板判定）、能力清單宣告、Compose UI：連線狀態、Shizuku 權限引導 | 首次啟動產生穩定 deviceId；UI 正確顯示 Shizuku 三種狀態（未裝/未啟/已授權） |
| P1-04 | desktop:core 與 WS Server | Ktor WS Server、Token 生成與常數時間驗證、hello/welcome、心跳 5s、離線判定、裝置表 | 錯誤 Token 被 4401 斷開；兩個 WS 連線並行互不干擾 |
| P1-05 | 命令路由與 CLI | CommandRouter（註冊表派發、correlationId 配對、timeout）、Clikt CLI：`pc devices`、`pc shell <deviceId> <cmd>` | CLI 對指定裝置執行指令，stdout 即時回顯；timeout 有明確錯誤 |
| P1-06 | 端到端整合與測試 | 多裝置 E2E、指數退避重連、命令 100 連發壓測、單元測試補齊 | 里程碑定義全部達成且有測試覆蓋 |

依賴：P1-01 → (P1-02、P1-03、P1-04 可並行) → P1-05 → P1-06。

## Phase 2：主力戰情室與高頻功能

**里程碑定義**：儀表板以 1 秒刷新顯示多裝置遙測折線圖；一鍵「遊戲模式」完成鎖 4G＋DND＋凍結清單，一鍵還原；熄屏靜默裝完 APK；logcat Crash 高亮串流；剪貼簿雙向同步延遲 < 1s；番茄鐘連動手機灰階。

| Issue | 標題 | 範圍 | 驗收 |
| --- | --- | --- | --- |
| P2-01 | 遙測採集器 | agentService TelemetryCollector：1s tick、CPU 各核心、電池、RAM、網路；GPU 適配表（Snapdragon/MediaTek）＋N/A 降級 | telemetry.frame 每秒送達；無 GPU 節點時不 crash |
| P2-02 | 戰情室儀表板 | 多裝置卡片、CPU 每核頻率折線、電池溫度/電流、RAM、網路狀態；60 秒即時窗＋5 分鐘趨勢窗 | 1 秒內刷新；兩台裝置同時顯示 |
| P2-03 | 場景引擎與一鍵聯動 | 場景模型（4G 鎖定＋DND＋凍結清單＋還原快照）、Windows 前景進程偵測（遊戲/IDE 名單）自動觸發、OEM fallback | 一鍵觸發→全部命令送達且結果回報；離開場景自動還原 |
| P2-04 | AppOps 與 Force-Stop 面板 | 記憶體大戶排序（dumpsys meminfo 解析）、右鍵 force-stop、appops 查詢/剝奪 | 面板列出 RSS 排序；force-stop 後進程消失 |
| P2-05 | 靜默 APK 安裝與顯示設定 | cmd.chunk 分塊串流→`pm install -r -g`、`pm trim-caches`、`wm size/density/refresh-rate` | 10MB APK 熄屏安裝成功；wm 三參數可設可還原 |
| P2-06 | Logcat 即時串流 | logcat.subscribe 訂閱制、層級/關鍵字過濾、Crash/Exception 高亮、暫停/清屏 | 訂閱後 < 500ms 看到新日誌；crash 行紅色高亮 |
| P2-07 | 系統級剪貼簿同步 | clipboard.setListener（shell 身分）、event.clipboardChanged 推送、雙向 set、衝突策略（最新者贏＋方向標示） | 手機複製→Windows < 1s；反向同 |
| P2-08 | 灰階專注聯動 | daltonizer 命令、白名單前景 App 暫時還原、番茄鐘（25/5）UI、結束自動還原 | 專注開啟→裝置灰階；相機在前景自動彩色；結束還原 |

依賴：全部依賴 P1-06；P2-01 → P2-02；P2-03 依賴 P2-01（網路類型顯示）；其餘彼此獨立可並行。

## Phase 3：進階黑科技與 AI 閉環

**里程碑定義**：AI Agent 透過 MCP 讀遙測、裝 APK、跑 shell、抓 log、dump UI 樹全程免人為；檔案管理器可瀏覽下載 `/Android/data`；手機音量鍵可休眠 Windows；scrcpy 虛擬屏把單一 App 投到桌面獨立視窗。

| Issue | 標題 | 範圍 | 驗收 |
| --- | --- | --- | --- |
| P3-01 | MCP Server（stdio） | 六工具（docs/MCP_TOOLS.md）、裝置離線回 protocol error、日誌環形緩衝查詢 | OpenCode/Antigravity 連上並完成「裝 APK→啟動→讀 crash log」閉環 |
| P3-02 | 私有目錄檔案管理器 | files.list/get/put/delete、分塊傳輸、GUI 樹狀瀏覽、路徑穿越防護 | 列出/上傳/下載 `/Android/data/<pkg>/` 檔案；越界路徑被拒 |
| P3-03 | 跨端 KeyMapper | MEDIA_BUTTON broadcast、可選 AccessibilityService 音量鍵組合、Windows 熱鍵→`input keyevent`、動作庫（PowerShell 腳本別名/媒體控制/休眠） | 藍牙鍵觸發 Windows 動作；Windows 快捷鍵控制手機 |
| P3-04 | 虛擬副屏（scrcpy Tier A） | bundle scrcpy、連線引導（無線偵錯/USB）、`--new-display --start-app` 獨立視窗、from Windows 啟動 | 1920x1080 虛擬屏內單 App 投射可操作 |
| P3-05 | 喚醒鎖獵殺 v2 | dumpsys power 深度解析、wakelock 排序、一鍵剝權（RUN_IN_BACKGROUND/WAKE_LOCK ignore）、還原 | 列出異常 wakelock；剝權後裝置喚醒次數下降可量化 |

依賴：全部依賴 Phase 2 完成；P3-01 與 P3-02 依賴 P2-05/P2-06 的既有命令；P3 各項彼此獨立可並行。

## 提示詞派工慣例

- 每個 Phase 以「單一超長規格書提示詞」一次交付（①背景→②常備授權→③鐵律→④參考檔案→⑤任務分節→⑥驗收自查），一個 session 依序完成該 Phase 多個 issue，每 issue 獨立 branch＋PR。
- 派工時明確記錄本次使用的 coding agent（Antigravity / OpenCode）與模型。
- agent 回報一律以倉庫實際狀態查證為準（PR state/diff/CI），不以回報文字為準。
