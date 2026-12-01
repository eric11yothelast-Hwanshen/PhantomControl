## 變更摘要

<!-- 一句話說明本 PR 做什麼，對應哪個 issue -->

Refs #<issue 編號>

## 模組範圍

<!-- 列出本次動到的模組，協助 reviewer 確認邊界 -->

- [ ] shared（協議變更：需同步 JSON Schema 與 docs/PROTOCOL.md）
- [ ] androidAgent
- [ ] agentService
- [ ] desktop/core
- [ ] desktop/app（UI 變更請附截圖）
- [ ] desktop/cli
- [ ] desktop/mcp-server

## 自查清單

- [ ] `./gradlew build` 通過
- [ ] 新功能有對應測試
- [ ] 錯誤路徑（命令失敗、逾時、斷線）已處理
- [ ] 未引入未經同意的依賴
