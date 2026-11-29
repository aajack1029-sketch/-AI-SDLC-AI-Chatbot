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

## 實測結果
後端 191 個測試全過後，以 dev_test 實測：

草稿（尚未建立）→ 取消：

![草稿](img/step3c-draft.png)
![取消](img/step3c-cancel.png)

第二張草稿 → 確認建立 → 產生 IT-0001：

![第二張草稿](img/step3c-second-draft.png)
![確認建立](img/step3c-confirmed.png)

再說一次「確認建立」不會重複建立；只說「開 IT 工單」會請使用者描述問題：

![無草稿與無內容](img/step3c-no-draft-and-empty.png)

## 實測發現
- 測試時不小心把「接著輸入『確認建立』」整句複製進描述，草稿因此帶有這段文字；流程本身正確（先草稿、確認後才建立），只是示範 IT-0001 的描述有多餘文字。
- 沒有草稿時單獨說「確認建立」，目前會交給一般對話（意圖 `GENERAL_CHAT`），由模型回覆「沒有待確認的草稿」，**確實沒有建立工單**，但回覆是模型生成的、句子可能被截斷。刻意不在伺服器端攔截，因為「確認」這類字也會用在交接 Issue 的確認流程，攔截會誤傷；Step 4 的確認卡片會用明確的按鈕取代文字確認。
