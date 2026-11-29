# Step 3b：Day 1–30 導引流程與 Mentor 推薦（Onboarding Agent 第二段）

對應設計 PDF 的 Step 3-B：新人每天知道「現在該做什麼」，遇到技術問題知道「該問誰」。

## 這次做了什麼
- **10 步導引流程**（`Data/onboarding_steps.json`）：領取設備、取得帳號、與 Mentor 見面（第 1 天）、安裝開發工具（第 2 天）、環境變數與啟動（第 3 天）、跑通測試（第 5 天）、第一份日報（第 7 天）、第一個小型修正（第 14 天）、第一個 PR（第 21 天）、30 天回顧（第 30 天）。每一步連到 3a 的 SOP 文件編號。
- **狀態機**：每一步依「到職第幾天」與「是否已完成」得到 `DONE / DUE（現在該做）/ UPCOMING（之後）`。進度存在 H2（`onboarding_profiles`、`onboarding_step_progress`，`schema.sql` 自動建立），只認登入者自己的 email，**不同新人互不可見**。
- **到職日**：預設是「第一次使用導引的那天」（= 第 1 天）；要指定到職日與 Mentor，編輯 `Data/onboarding_profiles.json`（已存在的資料不會被覆寫）。
- **Mentor 指派**：`onboarding_profiles.json` 內為 dev_test → 陳大明、dev2_test → 林小華（範例）。
- **Mentor 推薦**：問「前端打包的問題該問誰？」時，系統比對模組關鍵字（`Data/mentor_modules.json`：前端、後端 / API、雲端 / DevOps、資安、AI / 資料），用日報任務計算每位同仁在該模組的相關任務數，推薦前 3 名（排除自己，只看開發者／公開日報）。聯絡方式來自 `Data/mentors.json`（範例資料）。
- **新意圖 `ONBOARDING_FLOW`**（`OnboardingFlowRules` 規則先判斷，不經 Gemini）：
  - 「新人導引進度」→ Day N / 30、已完成幾步、現在該做與接下來的步驟
  - 「完成第 3 步」→ 記錄並回報進度（重複說不會重複記錄；不存在的步驟會被擋下）
  - 「我的 Mentor 是誰」→ 指派的 Mentor 與聯絡方式
  - 「前端打包的問題該問誰？」→ 依模組推薦
  - 順序仍是 Layer 1 防護 → 交接規則 → 導引操作規則 → 3a 導引問答規則 → LLM 分類。
- **API**：`GET /api/v1/onboarding/progress`、`POST /api/v1/onboarding/steps/{step}/complete`（DEVELOPER / MANAGER 可用，只讀寫自己的進度）。
- **前端**：開發者角色顯示「🎓 新人導引」面板（Day N / 30、進度條、Mentor、步驟清單與「標記完成」），並新增「🧭 導引進度」快速按鈕。

## 需要團隊決定
1. **Mentor 推薦會顯示同仁姓名與相關任務數**，資料來自歷史日報。是否可接受？若不行可改成只顯示姓名，或改用固定的 Mentor 名單。
2. 到職日預設為首次使用日；正式使用時是否由主管/管理員事先建立？
3. 聯絡方式、Mentor 名單目前都是模擬資料。

## 測試
新增 `OnboardingStepCatalogTests`、`OnboardingRepositoryTests`、`OnboardingFlowServiceTests`、`OnboardingFlowRulesTests`、`MentorServiceTests`、`OnboardingFlowHandlerTests`、`OnboardingProfileLoaderTests`；補 `DailyReportSqlRepositoryTests`（關鍵字計數）、`UserAuthorTests`（email 解析）、`ChatAssistantServiceTests`（路由與 Layer 1 仍先檢查）。

驗證：`.\mvnw.cmd clean test`，通過後**重啟後端**。（雲端環境無法編譯 Java，後端測試需在你的電腦跑；前端 `tsc`／`eslint`／`build` 已通過。）

## 實測結果
後端 172 個測試全過後，以 dev_test、dev2_test 實測。

面板（dev_test 初始、按完前 4 步後；dev2_test 有自己獨立的進度與 Mentor）：

![初始](img/step3b-panel-initial.png)
![按完前 4 步](img/step3b-panel-after-complete.png)
![dev2 面板](img/step3b-dev2-panel.png)

聊天（dev2_test）：

![導引進度](img/step3b-chat-status.png)
![我的 Mentor](img/step3b-chat-mentor-assigned.png)
![前端推薦](img/step3b-chat-recommend-frontend.png)
![DevOps 推薦](img/step3b-chat-recommend-devops.png)

## 實測發現與修正
- **「完成第一步」（中文數字）沒被規則抓到**：原本只認阿拉伯數字（第 1 步），中文數字掉到 LLM 一般對話，Gemini 還自己說「已完成 1 / 10 步」，但實際沒有記錄（隨後查進度仍是 0 / 10）。這是最危險的一種錯誤（模型亂報進度）。修正：步驟編號支援中文數字（一～十九、兩），並補測試；修正前截圖見 `img/step3b-chat-chinese-numeral-before-fix.png`，修正後重測如下（已記錄 1 / 10，再查進度一致）：

![修正後](img/step3b-chat-chinese-numeral-after-fix.png)
![修正後進度](img/step3b-chat-status-after-fix.png)
- 啟動前兩個測試的預期值寫錯、`MentorService` 有兩個建構子導致 Spring 載入失敗（8 個 Error），已修正。

## 已知限制
- 同仁姓名與任務數來自歷史日報，且樣本不多（前端只有 1 項），推薦只是參考。
