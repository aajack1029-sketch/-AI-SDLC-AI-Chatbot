# Step 3c：IT 支援工單（需明確確認才建立）

對應設計 PDF 的 `createItSupportTicket`：新人遇到設備、帳號、網路、軟體問題，可以直接在聊天視窗請系統開 IT 工單。這是「會寫入」的動作，所以**一律先給草稿、使用者明確回覆才建立**。

## 流程
1. 使用者：「開 IT 工單：筆電無法連上公司 VPN」
2. 系統回覆草稿（**尚未建立**）：申請人、自動分類（帳號與權限／網路與 VPN／設備／軟體／其他）、問題描述，並提示「確認建立」或「取消」。
3. 使用者回覆「**確認建立**」→ 才寫入資料庫並回覆工單編號（例如 IT-0001、狀態 OPEN）；回覆「取消」→ 草稿丟棄，什麼都不會建立。

## 安全設計
- **不交給 LLM 決定**：草稿與確認都由規則處理（`ItTicketRules`），Gemini 不會碰；`createItSupportTicket` 這個 `@Tool` 雖然存在，但只由 `ItTicketHandler` 在收到「確認建立」後以 `userConfirmed=true` 呼叫，沒有註冊給模型。`userConfirmed=false`、缺 email、描述空白或超過 500 字，一律不建立。
- 確認詞必須是**整句話**（確認建立／確認／確定建立／確認送出），「好像可以」「請確認建立前先告訴我」都不算；取消詞同理。
- 草稿存在伺服器記憶體，**綁定對話與登入帳號**，10 分鐘過期；別人無法確認你的草稿；重複說「確認建立」不會重複建立；新的請求會取代舊草稿。
- 「交接工單」（GitHub 交接 Issue 流程）不會被當成 IT 工單；Layer 1 防護仍在最前面。
- 工單存在 H2 `it_support_tickets`（`schema.sql` 自動建立），目前**不會**同步到外部系統（GitHub／Jira）。

## 其他
- 新意圖 `IT_SUPPORT_TICKET`；前端新增「🛠️ IT_SUPPORT_TICKET・IT 工單」快速按鈕。
- 完整的 HITL 確認卡片、稽核紀錄 `agent_action_logs` 屬 Step 4，到時這條流程會改接上去。

## 需要團隊決定
1. 工單要不要同步到真正的系統（例如 GitHub Issue 或公司的 IT 系統）？目前只存在本專案資料庫。
2. 分類是否要調整？目前是關鍵字粗分，只用來方便 IT 分流。

## 測試
新增 `ItTicketRulesTests`、`ItTicketRepositoryTests`、`ItSupportToolsTests`（未確認絕不建立）、`ItTicketHandlerTests`（草稿→確認、取消、過期、他人不能確認、不重複建立、對話獨立），並補 `ChatAssistantServiceTests` 路由。驗證：`.\mvnw.cmd clean test`，通過後重啟後端。（雲端環境無法編譯 Java；前端 `tsc`／`eslint`／`build` 已通過。）

## 實測句子
1. 開 IT 工單：筆電無法連上公司 VPN → 應出現草稿且「尚未建立」
2. 取消 → 應回「沒有建立任何 IT 工單」
3. 開 IT 工單：需要安裝 IntelliJ 授權 → 再回「確認建立」→ 應回工單編號
4. 再說一次「確認建立」→ 應回「沒有待確認」，不會再建一張
5. 開 IT 工單（沒有內容）→ 應請你描述問題
