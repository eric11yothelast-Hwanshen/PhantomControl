# 幻控 PhantomControl — MCP Server 工具定義

> 準據版本 v1.0。MCP Server 以 stdio 運行於 Windows 端，與 GUI/CLI 共用 desktop:core。目標相容 MCP 2025-11-25；2026-07-28（stateless core）列為升級目標。Kotlin SDK（社群）為主選，不穩定時 fallback 為手寫 stdio JSON-RPC loop。

## Server 資訊

- name: `phantomcontrol`
- version: 對齊應用版本號
- 沒有裝置上線時：工具呼叫回 MCP protocol error（訊息含目前裝置清單狀態）。

## 工具定義

### list_devices

```json
{ "name": "list_devices",
  "description": "列出所有已註冊的 Android 裝置與線上狀態",
  "inputSchema": { "type": "object", "properties": {} } }
```
回傳：裝置陣列 `[{ deviceId, model, androidVersion, online, capabilities, lastSeenTs }]`

### get_device_telemetry

```json
{ "name": "get_device_telemetry",
  "description": "讀取裝置即時遙測（CPU 各核心頻率、電池、RAM、網路）；windowSeconds=0 表僅最新一幀",
  "inputSchema": { "type": "object",
    "required": ["deviceId"],
    "properties": {
      "deviceId": { "type": "string" },
      "windowSeconds": { "type": "integer", "default": 0 } } } }
```
回傳：telemetry.frame 陣列（或最新一幀）。

### install_apk

```json
{ "name": "install_apk",
  "description": "將本機 APK 靜默安裝到指定裝置（經 cmd.chunk 分塊推送 + pm install）",
  "inputSchema": { "type": "object",
    "required": ["deviceId", "apkPath"],
    "properties": {
      "deviceId": { "type": "string" },
      "apkPath": { "type": "string", "description": "Windows 本機絕對路徑" },
      "grantPermissions": { "type": "boolean", "default": true },
      "launchActivity": { "type": "string", "description": "安裝後啟動，如 com.pkg/.MainActivity" } } } }
```
回傳：`{ ok, session, installed: true } `；launchActivity 指定時附啟動結果。

### exec_shizuku_shell

```json
{ "name": "exec_shizuku_shell",
  "description": "以 Shizuku（UID 2000）權限在裝置端執行 shell 指令",
  "inputSchema": { "type": "object",
    "required": ["deviceId", "command"],
    "properties": {
      "deviceId": { "type": "string" },
      "command": { "type": "string" },
      "timeoutMs": { "type": "integer", "default": 15000 } } } }
```
回傳：`{ exitCode, stdout, stderr }`。危險指令黑名單（rm -rf /、recovery 等）在 core 層攔截。

### read_logcat

```json
{ "name": "read_logcat",
  "description": "讀取裝置 logcat 環形緩衝（預設最近 200 行，可過濾 Crash/Exception）",
  "inputSchema": { "type": "object",
    "required": ["deviceId"],
    "properties": {
      "deviceId": { "type": "string" },
      "filter": { "type": "string", "description": "關鍵字過濾，如 FATAL EXCEPTION" },
      "lines": { "type": "integer", "default": 200 } } } }
```
回傳：日誌行陣列（含層級與時間戳）。

### dump_ui_hierarchy

```json
{ "name": "dump_ui_hierarchy",
  "description": "取得裝置當前畫面 UI 節點樹（uiautomator dump）",
  "inputSchema": { "type": "object",
    "required": ["deviceId"],
    "properties": {
      "deviceId": { "type": "string" },
      "format": { "type": "string", "enum": ["xml", "json"], "default": "xml" } } } }
```
回傳：節點樹字串（json 格式為已解析結構）。

## 擴充原則

- 每個 MCP 工具必須是 core 既有命令的薄包裝；不得在 MCP 層實作新系統互動。
- 新工具先進本文件與 shared 模型，再實作。
- 任何工具皆不得暴露任意 PowerShell 執行或無路徑限制的檔案寫入。

## 啟動方式（stdio 分發腳本）

建置分發包：

```bash
./gradlew :desktop:mcp-server:installDist
```

於 AI Agent 客戶端（如 OpenCode / Claude Desktop / Antigravity）設定 stdio MCP Server：

```json
{
  "mcpServers": {
    "phantomcontrol": {
      "command": "desktop/mcp-server/build/install/mcp-server/bin/mcp-server"
    }
  }
}
```

Windows 環境請指向 `desktop\mcp-server\build\install\mcp-server\bin\mcp-server.bat`。

## AI 閉環示範流程（裝 APK → 啟動 → 讀 Crash Log）

1. `list_devices` 確認目標裝置 `online: true` 與 `deviceId`。
2. `install_apk` 傳入 `{ "deviceId": "<id>", "apkPath": "C:\\path\\to\\app-debug.apk", "grantPermissions": true, "launchActivity": "com.example.app/.MainActivity" }`，自動分塊安裝並執行 `am start -n com.example.app/.MainActivity`。
3. `read_logcat` 傳入 `{ "deviceId": "<id>", "filter": "FATAL EXCEPTION", "lines": 200 }`，若尚未訂閱將自動臨時 `logcat.subscribe`、擷取日誌並於讀取後退訂釋放進程。
4. 若需檢查當下畫面元素，呼叫 `dump_ui_hierarchy` 傳入 `{ "deviceId": "<id>", "format": "json" }` 取得結構化節點樹。

