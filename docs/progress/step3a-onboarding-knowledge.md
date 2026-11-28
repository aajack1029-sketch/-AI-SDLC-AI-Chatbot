# Step 3a：新人導引與公司政策知識庫（Onboarding Agent 第一段）

對應設計 PDF 的 Step 3-A：在 Qdrant 新增專屬的 `company_policy`（公司政策福利）與 `onboarding_sop`（軟體環境教學）collection，並讓新人在聊天視窗直接詢問。

## 這次做了什麼
- **兩個新的 Qdrant collection**：`company_policy`（4 份）、`onboarding_sop`（5 份）。啟動時由 `OnboardingKnowledgeLoader` 載入（開關為 `app.onboarding.ingestion.enabled`，預設開啟，**與日報的 `app.ingestion.enabled` 彼此獨立**），文件以 `document_id` 產生固定 UUID，重複啟動只會覆寫。
- **新意圖 `ONBOARDING_GUIDE`**：新人導引、環境建置、Git/PR 流程、公司政策福利、「日報該怎麼寫」。
  - 固定句型由 `OnboardingIntentRules` 先判斷（延續 2c 學到的：Gemini 的意圖分類不穩定），沒命中才交給 Gemini；規則刻意保守，已對照既有 34 句測試問題，確認不會攔截「目前測試機 IP」、「某人最近做了什麼」、「請假交接」、「開立交接 Issue」。
  - 命中後只檢索這兩個 collection，**不會碰任何人的日報**。
- **日報撰寫指南與公版範例**（團隊討論結論）：`DOC-SOP-REPORT-001` 說明日報三個欄位、進度與優先度寫法、卡關怎麼寫，並附一份虛構的公版範例與「新增日報：」的使用方式。回答時會標明範例為虛構，不會引用任何同仁的真實日報。
- 回答會列出來源文件名稱與編號，前端顯示為資料來源標籤。
- 前端新增「🎓 ONBOARDING_GUIDE・新人導引」快速按鈕。

## 內容說明
- 政策與福利文件（請假、工時、福利、報帳）是**模擬資料**，標題標示「（範例）」，內文也註明以公司實際制度為準。
- `DOC-SOP-ENV-001`（環境建置）、`DOC-SOP-GIT-001`（Git/PR 流程）依本專案實際做法撰寫（JDK 21、啟動順序、`npm.cmd`、環境變數檔不可提交），可直接沿用。
- 所有內容放在 `demo/src/main/resources/Data/company_policy.json`、`onboarding_sop.json`，之後要換成真實制度，直接修改 JSON 後重啟後端即可。

## 實測發現與修正
第一次實測時，意圖判斷正確（`ONBOARDING_GUIDE`），但三句都回「未找到相關內容」。後端 log 顯示「啟動時資料匯入已停用」：新的載入器當時共用日報的 `app.ingestion.enabled`，而開發機的終端機設了 `APP_INGESTION_ENABLED=false`（避免每次重匯 72 份日報），所以兩個新 collection 是空的。修正：新人導引改用獨立開關，預設開啟。

## 測試
新增 `OnboardingIntentRulesTests`、`OnboardingKnowledgeServiceTests`、`OnboardingKnowledgeLoaderTests`，並補 `ChatAssistantServiceTests`（意圖路由、有檢索結果時引用來源、查不到時請洽 Mentor 且不呼叫模型）、`LlmIntentClassifierTests`；`DemoApplicationTests` 加入兩個新 vector store 的 mock。

驗證指令：`.\mvnw.cmd clean test`，通過後**重啟後端**，並確認 Docker 的 Qdrant 在執行。結果：**138 個測試，0 失敗、0 錯誤**。

![3a 測試全數通過](img/step3a-test-success.png)

## 實際畫面
**日報怎麼寫**：依 SOP 說明三個欄位與撰寫重點，並說明用「新增日報：」提交。

![日報撰寫指南](img/step3a-report-guide.png)

**本機環境建置**：條列步驟（JDK 21、啟動順序、`npm.cmd`、環境變數檔不可提交）。

![環境建置](img/step3a-env-setup.png)

**特休**：回答制度內容，並提醒是範例資料、以公司實際制度為準，附來源文件編號。

![特休制度](img/step3a-leave-policy.png)

**回歸確認**：「目前測試機的 IP 是多少？」仍是 `ENVIRONMENT_DOC`，回答 192.168.1.105 並附來源（修正前的第一次實測畫面，意圖標籤與回答皆正常）。

> 第一次實測（知識庫是空的）三句都回「未找到相關內容」，修正開關後才有上面的結果。

## 接下來
- 3b：Day 1～30 分步導引（多輪對話、進度會記住）與 Mentor 推薦。
- 3c：`createItSupportTicket` 工具，幫新人開 IT 申請單（需明確確認後才執行）。
