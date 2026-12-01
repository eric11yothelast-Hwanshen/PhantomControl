# AGENTS.md — AI IDE 共通規範

本檔案是 Google Antigravity / OpenCode 等 coding agent 在本倉庫作業時的共通準據。

## 倉庫佈局與模組邊界

| 模組 | 內容 | 禁止事項 |
| --- | --- | --- |
| `shared/` | KMP 協議模型（android + jvm targets） | 不得引入 Android 或 JVM 專屬 API（必須 commonMain 可編譯） |
| `androidAgent/` | App UI、WS client、AIDL client | 不得直接呼叫系統命令（一律經由 agentService） |
| `agentService/` | Shizuku UserService、高權限實作 | 不得持有 UI；回傳值必須可序列化 |
| `desktop/core` | 設備管理、命令路由、遙測、場景引擎 | 不得依賴 Compose Desktop / CLI / MCP |
| `desktop/app|cli|mcp-server` | 三個薄殼介面 | 不得各自實作業務邏輯（一律呼叫 core） |

## 鐵律（違反即退回）

1. **協議單一準據**：所有訊息模型只在 `shared/` 定義一次，使用 kotlinx.serialization；修改協議必須同步更新 `shared/src/commonMain/resources/schemas/` 內 JSON Schema 與 `docs/PROTOCOL.md`。
2. **不通過驗證不得回報完成**：交付前必須執行 `./gradlew build` 與相關模組測試且全綠。
3. **不跨界**：僅修改 issue 範圍內的模組；動到 `shared/` 協議的變更必須在 issue/PR 明確標示。
4. **不擅自加依賴**：新增第三方依賴必須先在 issue 留言列出 groupId/artifact/version 與理由。
5. **錯誤顯式處理**：命令層必須回傳 `cmd.result`（含 exitCode/stdout/stderr），不得吞錯誤。
6. **不 force push main**；branch 命名 `feature/P2-05-silent-apk-install` 風格。
7. 程式碼識別字用英文，註解與 UI 文案用繁體中文（台灣用語）。

## 驗證命令

```bash
./gradlew build                          # 全倉庫
./gradlew :androidAgent:assembleDebug    # Android APK
./gradlew :desktop:app:packageDistributionForCurrentOS   # 桌面安裝包
./gradlew :shared:allTests :desktop:core:test
```

## 參考文件

- 架構：`docs/ARCHITECTURE.md`
- 通訊協議（唯一準據）：`docs/PROTOCOL.md`
- MCP 工具：`docs/MCP_TOOLS.md`
- 階段與 issue：`docs/PHASES.md`
