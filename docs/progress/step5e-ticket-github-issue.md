# Step 5e：IT 工單同步建立 GitHub Issue

團隊決議（2026-12-02）：專題展示與測試階段允許連外網，以完整呈現 Multi-Agent 跨系統執行與 LLM 推理；正式上線的替換方案寫在 [`docs/deployment/production-replacement.md`](../deployment/production-replacement.md)。因此 5e 解除暫緩。

## 做了什麼
- 使用者在聊天建立 IT 工單時，流程不變：草稿 → 確認卡片 → 按「確認建立」。**確認後**工單寫入資料庫，並（若有開啟）在 GitHub 開一張對應的 Issue；沒按確認不會有任何 Issue。
- 回覆多一行：`・GitHub Issue：<網址>`。
- Issue 內容：標題 `[IT-0007][網路與 VPN] 問題摘要…`（摘要超過 80 字會截短）、標籤 `it-ticket`；內文只有工單編號、分類、申請人 Email、建立時間、問題描述。不放其他資料。
- **GitHub 失敗不影響工單**：連不上、token 無效、沒有權限、repo 找不到等，工單仍照常建立，回覆多一行「GitHub 同步失敗：原因。工單已建立，不受影響」，原因是 401／403／404／410／422／連線失敗的中文說明。
- 單向同步：工單 → Issue。Issue 的後續變動（關閉、留言）不會回寫到工單。
- 工單資料表新增 `github_issue_url` 欄位（舊資料庫啟動時自動補欄位），記下對應 Issue 網址。
- 操作紀錄（沿用 4d）：結果欄位會寫「IT-0007＋GitHub Issue」或「IT-0007（GitHub 同步失敗）」。
- **預設關閉**。這個功能和既有的「交接 Issue」（`GITHUB_REPO`）是分開的設定，可以建到不同 repo。

## 設定（要用才需要）
PowerShell，在啟動後端的同一個視窗：
```powershell
$env:IT_TICKET_GITHUB_ENABLED="true"
$env:IT_TICKET_GITHUB_REPO="擁有者/模擬工單repo名稱"
$env:IT_TICKET_GITHUB_TOKEN="ghp_你的token"
```
- token 只需要該 repo 的 **Issues: Read and write** 權限（Fine-grained token 選那個 repo 即可）。測試期可用個人帳號；正式使用建議改專用帳號。
- token、repo 只放環境變數，不寫進程式或 Git。
- 該 repo 需要開啟 Issues 功能。

## 測試
`TicketIssueSyncTests`（成功建立並回傳網址、功能關閉不呼叫、缺設定、各種 HTTP 錯誤的中文原因、連線失敗、長摘要截短）、`ItTicketHandlerTests` 新增 3 項（確認後同步並記下網址、GitHub 失敗不影響工單、未開啟時回覆沒有 GitHub 行）。
驗證：`.\mvnw.cmd clean test`，通過後重啟後端、重新整理前端。

## 實測方式
1. 不設定任何環境變數（預設關閉）：用 dev_test 說「開 IT 工單：筆電無法連上公司 VPN」→ 確認卡片 → 確認 → 回覆沒有 GitHub 行（和以前一樣）。
2. 設定上面三個環境變數，重啟後端：重做一次 → 回覆多出 Issue 網址；到模擬工單 repo 看到 `[IT-000X][網路與 VPN] …`，內容正確。
3. 到 dev_test 的「操作紀錄」看到這筆，結果為「IT-000X＋GitHub Issue」。
4. 故意把 `IT_TICKET_GITHUB_TOKEN` 設成錯的、重啟、再建一張 → 工單照樣建立，回覆顯示「GitHub 同步失敗：GitHub 不接受目前的 token（HTTP 401）…」；操作紀錄為「（GitHub 同步失敗）」。
5. 按「取消」或不確認 → repo 沒有新增 Issue。
6. 測完把環境變數清掉：`Remove-Item Env:IT_TICKET_GITHUB_ENABLED, Env:IT_TICKET_GITHUB_TOKEN, Env:IT_TICKET_GITHUB_REPO`。

## 目前不做的事
- Issue 狀態回寫工單、同步失敗後的自動重試（目前由管理者視需要處理；之後可加「重新同步」）。
- 正式上線改接地端 GitLab／Jira：見 `docs/deployment/production-replacement.md`，同步邏輯已集中在 `TicketIssueSync`，替換時只要換這一個元件。

## 實測結果（全部通過）
- 測試 354 項全過：`img/step5e-1-tests-354.png`。
- 預設關閉時建立工單，回覆沒有 GitHub 那一行（IT-0004）：`img/step5e-2-disabled-no-github-line.png`。
- 開啟後建立工單 IT-0005，回覆附上 Issue 網址：`img/step5e-3-issue-created.png`；模擬工單 repo 出現 `[IT-0005][網路與 VPN] 筆電無法連上公司 VPN`，標籤 `it-ticket`：`img/step5e-4-github-issue-list.png`。
- 操作紀錄結果為「IT-0005＋GitHub Issue」：`img/step5e-5-audit-log-synced.png`。
- 按「取消」：沒有建立工單、也沒有新增 Issue：`img/step5e-6-cancel.png`。
- token 設錯：工單 IT-0006 仍建立，回覆顯示「GitHub 同步失敗：GitHub 不接受目前的 token（HTTP 401）」：`img/step5e-7-sync-failed.png`；操作紀錄為「IT-0006（GitHub 同步失敗）」，取消那筆為「已取消」：`img/step5e-8-audit-log-failed-cancelled.png`。
- 測完已清除三個 `IT_TICKET_GITHUB_*` 環境變數。
