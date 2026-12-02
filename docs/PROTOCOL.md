# 幻控 PhantomControl — 通訊協議規範 v1

> 準據版本 v1.0（2026-12-01）。JSON Schema 存放於 `shared/src/commonMain/resources/schemas/`，為電腦可讀的唯一準據；本文件為人類可讀規範，兩者必須同步修改。

## 1. 傳輸模型

- 底層：WebSocket（建議 wss；純 ws 僅限可信 LAN/Tailscale）。
- 編碼：所有幀皆為 UTF-8 JSON text frame；二進位內容（APK、檔案、截圖）一律 base64 包於 JSON（v1 簡化）。
- 拓撲：Windows 為 Server；每台 Android 裝置一條連線，以 `deviceId` 識別。
- 節奏：Server 每 5 秒 ping；15 秒未獲 pong 判離線；Agent 指數退避重連（1s 起、30s 上限）。

## 2. 訊息封裝（Envelope）

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "$id": "pc/envelope.schema.json",
  "title": "PhantomControl Envelope v1",
  "type": "object",
  "required": ["v", "type", "msgId", "ts"],
  "properties": {
    "v": { "const": 1 },
    "type": { "type": "string", "pattern": "^[a-z][a-zA-Z0-9]*(\.[a-z][a-zA-Z0-9]*)+$" },
    "msgId": { "type": "string", "format": "uuid" },
    "replyTo": { "type": "string", "format": "uuid" },
    "deviceId": { "type": "string" },
    "ts": { "type": "integer" },
    "payload": { "type": "object" }
  },
  "additionalProperties": false
}
```

規則：`replyTo` 在回應類訊息必填；Server 廣播類（單連線裝置訊息）不檢查 `deviceId`；Agent 送出的一切幀必含自身 `deviceId`。

## 3. 驗證

1. WS 建立後**第一幀**必須是 `agent.hello`（含 authToken）。
2. Server 以常數時間比對 Token；通過回 `server.welcome`，失敗回 `error`（code=auth_denied）並以 close code 4401 斷開。
3. Token 由 Windows 端首次啟動生成（32 bytes），以 QR/文字呈現供 Agent 匯入。
4. Server 能力於 welcome 中宣告（如支援的命令清單版本）。

```json
{
  "$id": "pc/agent.hello.payload.json",
  "type": "object",
  "required": ["deviceId", "authToken", "deviceInfo", "capabilities"],
  "properties": {
    "deviceId": { "type": "string" },
    "authToken": { "type": "string" },
    "deviceInfo": { "type": "object", "properties": {
      "model": { "type": "string" }, "brand": { "type": "string" },
      "androidVersion": { "type": "string" }, "sdkInt": { "type": "integer" },
      "screenSize": { "type": "string" }, "isTablet": { "type": "boolean" },
      "batteryCapacityMah": { "type": "integer" } } },
    "capabilities": { "type": "array", "items": { "type": "string" } }
  }
}
```

```json
{
  "$id": "pc/server.welcome.payload.json",
  "type": "object",
  "required": ["ok"],
  "properties": {
    "ok": { "type": "boolean" },
    "serverVersion": { "type": "string" },
    "heartbeatMs": { "type": "integer", "default": 5000 },
    "commandRegistryVersion": { "type": "integer" }
  }
}
```

## 4. 心跳

`server.ping` payload 為 `{}`；Agent 必須回 `agent.pong`（payload 可含 `loadPct` 供 Server 側顯示）。

## 5. 遙測

`telemetry.frame`：Agent 每 1000ms 一次（可由 welcome 調整 `telemetryIntervalMs`）。

```json
{
  "$id": "pc/telemetry.frame.payload.json",
  "type": "object",
  "required": ["cpu", "battery", "mem", "net"],
  "properties": {
    "cpu": { "type": "array", "items": { "type": "object", "required": ["core", "freqKHz"], "properties": {
      "core": { "type": "integer" }, "freqKHz": { "type": "integer" },
      "minFreqKHz": { "type": "integer" }, "maxFreqKHz": { "type": "integer" },
      "loadPct": { "type": "number" } } } },
    "gpu": { "type": "object", "properties": {
      "freqKHz": { "type": "integer" }, "loadPct": { "type": "number" } } },
    "battery": { "type": "object", "properties": {
      "tempDeciC": { "type": "integer" },
      "currentMa": { "type": "integer", "description": "正=放電，負=充電（BatteryManager 慣例）" },
      "voltageMv": { "type": "integer" }, "levelPct": { "type": "integer" },
      "charging": { "type": "boolean" } } },
    "mem": { "type": "object", "properties": {
      "totalMb": { "type": "integer" }, "usedMb": { "type": "integer" },
      "availableMb": { "type": "integer" } } },
    "net": { "type": "object", "properties": {
      "type": { "type": "string", "enum": ["wifi", "cellular", "ethernet", "none"] },
      "cellularGen": { "type": "string", "enum": ["4g", "5g", "unknown"] },
      "rxKbps": { "type": "number" }, "txKbps": { "type": "number" },
      "latencyMs": { "type": "integer" } } }
  }
}
```

## 6. 命令往返

### cmd.request / cmd.result

```json
{
  "$id": "pc/cmd.request.payload.json",
  "type": "object",
  "required": ["cmd", "args"],
  "properties": {
    "cmd": { "type": "string", "description": "命令註冊表內名稱" },
    "args": { "type": "object" },
    "timeoutMs": { "type": "integer", "default": 15000 }
  }
}
```

```json
{
  "$id": "pc/cmd.result.payload.json",
  "type": "object",
  "required": ["ok", "cmd"],
  "properties": {
    "cmd": { "type": "string" },
    "ok": { "type": "boolean" },
    "exitCode": { "type": "integer" },
    "stdout": { "type": "string" }, "stderr": { "type": "string" },
    "data": { "type": "object", "description": "命令專屬結構化回傳" },
    "error": { "type": "object", "properties": {
      "code": { "type": "string" }, "message": { "type": "string" } } }
  }
}
```

Server 產生 correlationId（request 的 msgId），Agent 回傳的 cmd.result 以 replyTo 綁回。Server 在 timeoutMs 內未收到即回逾時錯誤給呼叫方（GUI/CLI/MCP），Agent 稍後送達的結果標記為 orphan 丟棄並記 log。

### 分塊串流

大酬載（APK、檔案、長輸出）以 `cmd.chunk` 分塊：

```json
{
  "$id": "pc/cmd.chunk.payload.json",
  "type": "object",
  "required": ["streamId", "seq", "b64"],
  "properties": {
    "streamId": { "type": "string" },
    "seq": { "type": "integer" },
    "b64": { "type": "string", "description": "256KB 原始資料的 base64" },
    "totalBytes": { "type": "integer" },
    "checksum": { "type": "string", "description": "整體 SHA-256，僅 chunkEnd" }
  }
}
```

接收端收到 `cmd.chunkEnd` 校驗 checksum 後才交付命令處理。

## 7. 命令註冊表

| cmd | args | 回傳 data | 模組 |
| --- | --- | --- | --- |
| `shell.exec` | { command, timeoutMs? } | { exitCode, stdout, stderr } | 骨幹 |
| `apk.install` | { streamId, fileName, grantPermissions? } | { session, message? } | P2-05/P3-01 |
| `apk.uninstall` | { packageName } | {} | P2-05 |
| `app.forceStop` | { packageName } | {} | P2-04 |
| `app.clearCache` | {} | { freedBytes?, note } | P2-05 |
| `appops.query` | { packageName } | { packageName, ops[] } | P2-04 |
| `appops.set` | { packageName, op, mode } | {} | P2-04 |
| `app.freeze` / `app.unfreeze` | { packageName } | {} | P2-03 |
| `network.setMode` | { preferred: "4g" 或 "auto" } | { applied, actualGen, snapshotValue? } | P2-03 |
| `dnd.enable` / `dnd.disable` | {} | { previousMode? } | P2-03 |
| `display.set` | { size?, density?, refreshRate?, restore? } | { snapshot } | P2-05 |
| `logcat.subscribe` / `logcat.unsubscribe` | { filter?, level? } / { subscriptionId } | { subscriptionId } / {} | P2-06 |
| `clipboard.get` / `clipboard.set` | {} / { text } | { text } | P2-07 |
| `clipboard.setListener` | { enabled } | {} | P2-07 |
| `files.list` | { path } | { path, entries[] } | P3-02 |
| `files.get` / `files.put` | { path } / { streamId, path } | { streamId, totalBytes, checksum } / {} | P3-02 |
| `files.delete` | { path, confirm? } | { path, deleted, items[] } | P3-02 |
| `proc.snapshot` | { scope: "meminfo" 或 "power", includeBatteryStats? } | { meminfo: processes[] 或 power: wakefulness?, wakelocks[], totalWakeups?, availability } | P2-04/P3-05 |
| `grayscale.set` | { enabled, whitelist? } | {} | P2-08 |
| `ui.hierarchy` | { format } | { format, xml? 或 json? } | P3-01 |
| `keymapper.bind` | { keyCombo, action } | { bindingId } | P3-03 |
| `input.key` | { keyCode, longPress? } | {} | P3-03 |
| `vdisplay.create` / `vdisplay.destroy` | { width, height, dpi, packageName, videoCodec?, adbSerial? } / { displayId } | { displayId, state } / {} | P3-04（desktop-local，不派發至裝置） |

新增命令規則：先加 shared 模型與 schema、再兩端實作；Server 對未註冊 cmd 回 `error(capability_missing)`。

## 8. 事件（裝置主動推送）

| type | payload 重點 | 觸發 |
| --- | --- | --- |
| `event.logcat` | { subscriptionId, level, tag, line } | 訂閱中有新日誌 |
| `event.clipboardChanged` | { text, deviceTs } | 手機剪貼簿變更 |
| `event.keyEvent` | { source: "media" 或 "volume", combo, ts } | KeyMapper 攔截到觸發鍵（舊版相容） |
| `event.keyPressed` | { keyCode, comboId?, deviceTs } | KeyMapper 攔截到藍牙媒體鍵或音量組合鍵 |

事件無 replyTo；Server 端事件匯流排分發給 GUI/MCP 環形緩衝。

## 9. 錯誤碼

| code | 意義 | 重試建議 |
| --- | --- | --- |
| `auth_denied` | Token 錯誤 | 重新匯入 Token |
| `capability_missing` | 裝置未宣告能力 | 檢查能力清單 |
| `command_timeout` | 逾時 | 依命令冪等性決定 |
| `shell_failed` | shell 執行失敗 | 檢查 exitCode/stderr |
| `unsupported` | 版本不支援 | 升級或降級 UI |
| `protocol_violation` | 格式不符 | 視為對方實作錯誤，斷開 |

## 10. 版本政策

- Envelope `v` 為整數；不相容變更才 +1，並在 hello/welcome 協商。
- 向後相容變更（加可選欄位、加新 cmd/事件）不升版本，但 shared 內的 `PROTOCOL_REGISTRY_VERSION` 常數 +1 供兩端偵測。
