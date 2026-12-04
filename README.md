# SDLC AI Chatbot

以 React、Spring Boot、Google Gemini 與 Qdrant 建置的**多 Agent 軟體開發流程助理**。員工與主管用對話完成日報檢索與寫入、工作交接、新人導引、IT 工單、進度與停滯分析等工作；所有「會改動資料」的動作都先經使用者確認並留下操作紀錄。

> 專案目前處於專題展示與測試階段，允許連線外網（Gemini、GitHub）。正式上線改接地端方案，見 [正式上線替換方案](./docs/deployment/production-replacement.md)。

## 功能一覽

| 領域 | 說明 |
|---|---|
| 日報檢索與寫入 | 依意圖檢索權威知識文件、同仁日報、GitHub 事件並附來源；聊天輸入「新增日報：…」即寫入 |
| 工作交接 | 任務去重、分類與優先度排序的交接摘要（API、畫面、聊天三種入口）；可建立 GitHub 交接 Issue |
| 新人導引 | 公司政策與 SOP 問答、引導流程、Mentor 指派、到職日由主管核准 |
| IT 工單 | 對話建立工單（確認卡片後才寫入），可同步在 GitHub 開 Issue（選用） |
| 進度與停滯分析 | 停滯任務偵測、週趨勢（加權回報量、平均進度）、平日 09:30 排程提醒 |
| 操作紀錄 | 代理人替你做的每個動作都留紀錄；只有本人看得到，經要求才分享給主管；保留 45 天，清理須主管確認 |
| 後台管理 | ADMIN 建立帳號與變更角色，所有操作寫入紀錄 |

各功能的設計與實測截圖在 [`docs/progress/`](./docs/progress/)，依 Step 順序排列。

## 角色與權限

| 角色 | 可以做什麼 |
|---|---|
| `DEVELOPER`（員工） | 聊天、新增日報；只能檢索與分析**自己**的日報；只看得到自己的操作紀錄與提醒 |
| `MANAGER`（部門主管） | 員工能做的事，加上查看全部同仁、核准到職日、手動執行停滯偵測、確認稽核清理 |
| `ADMIN`（後台管理者） | 只能使用 `/api/v1/admin/**`（建立帳號、變更角色）；不能使用聊天與日報 API |

安全設計重點：
- 身分與角色**只**來自後端驗證過的 Firebase ID Token（簽章、issuer、audience、有效期限），`roles` claim 決定權限；請求本文裡的 `role`、email 一律不採用。
- 兩層防護：Layer 1 輸入防護（Prompt Injection 攔截）；Layer 2 依角色與作者在 Qdrant 查詢與各服務層雙重過濾資料。
- 所有寫入類動作先出確認卡片，確認後才執行；結果（已執行／已取消／失敗）都記錄。
- 角色變更後，對方需重新登入才會生效（角色在 token 裡）。

## 系統架構

```
React (my-ai-ui)  ──Bearer Firebase ID Token──▶  Spring Boot (demo)
                                                  ├─ Guardrail → 意圖路由（規則優先，其餘交給 LLM 分類）
                                                  ├─ 各專責處理器：交接／新人導引／IT 工單／停滯與趨勢／到職日核准／操作紀錄
                                                  ├─ RAG 檢索 → Gemini 回答（附來源）
                                                  ├─ SQL（H2，結構化日報、任務、工單、提醒、操作紀錄）
                                                  └─ Qdrant（權威文件、日報、GitHub 事件、公司政策與 SOP）
```

- 前端：`my-ai-ui/`（React + TypeScript + Vite）
- 後端：`demo/`（Spring Boot 4、Spring AI）；更詳細的 RAG、GitHub MCP、評測設定見 [`demo/README.md`](./demo/README.md)
- 結構化資料用 SQL 計算（進度、去重、統計），語意檢索用 Qdrant，**數字不經過 LLM**。

## 環境需求

- Java 17+（專案內建 `mvnw`）
- Node.js 與 npm
- Docker（執行 Qdrant）
- Google Gemini API Key
- Firebase 專案（Authentication，Email/Password）
- 選用：GitHub Personal Access Token（交接 Issue、工單同步、事件同步）

## 快速啟動

**1. 啟動 Qdrant**（第一次）
```powershell
docker run -d --name qdrant-dev -p 6333:6333 -p 6334:6334 qdrant/qdrant:v1.18.0
# 之後只需要：docker start qdrant-dev
```

**2. 啟動後端**（PowerShell；環境變數必須設在啟動後端的同一個視窗）
```powershell
cd demo
$env:GOOGLE_API_KEY="你的_GEMINI_API_KEY"
$env:FIREBASE_PROJECT_ID="sdlc-ai-chatbot-e017d"
$env:JWT_ISSUER_URI="https://securetoken.google.com/$env:FIREBASE_PROJECT_ID"
.\mvnw.cmd spring-boot:run
```
- 第一次啟動會把權威文件與範例日報寫入 Qdrant；之後加 `$env:APP_INGESTION_ENABLED="false"` 可跳過重複寫入。
- 後端預設在 `http://localhost:8080`。改環境變數後需重啟後端。
- 若遇到 Gemini 流量限制，可用 `$env:GEMINI_CHAT_MODEL="gemini-3.5-flash-lite"` 換模型。

**3. 啟動前端**
```powershell
cd my-ai-ui
npm install
npm run dev
```
開啟 <http://localhost:5173/>，用 Firebase 帳號登入。

**4. 建立與設定帳號**
- 後台：先用腳本把某個帳號設成 `ADMIN`，之後可在後台畫面建立帳號與改角色（需設 `APP_ADMIN_ENABLED=true`，見下表）。
- 設定角色的腳本：`scripts/firebase-admin`（`npm run set-role`），使用本機 `gcloud auth application-default login` 憑證。
- 員工與主管帳號要對應日報作者姓名（`demo/src/main/resources/Data/user_authors.json` 或後台建立時填寫），否則查不到自己的日報。

## 環境變數

只有標示「必要」的一定要設，其餘都有預設值。**token 與金鑰只放環境變數，不要寫進程式或提交到 Git。**

| 變數 | 用途 | 預設 |
|---|---|---|
| `GOOGLE_API_KEY` | Gemini API（必要） | — |
| `FIREBASE_PROJECT_ID`、`JWT_ISSUER_URI` | 驗證 Firebase ID Token（必要） | — |
| `GEMINI_CHAT_MODEL` | 聊天模型 | `gemini-3.5-flash-lite` |
| `APP_INGESTION_ENABLED` | 啟動時是否匯入知識文件與日報 | `true` |
| `QDRANT_HOST`、`QDRANT_PORT` | Qdrant 位置 | `localhost`、`6334` |
| `APP_DB_URL`、`APP_DB_USER`、`APP_DB_PASSWORD` | SQL 資料庫 | 本機 H2 檔案 `demo/data/` |
| `APP_CORS_ALLOWED_ORIGIN` | 允許的前端來源 | `http://localhost:5173` |
| `APP_ADMIN_ENABLED` | 啟用後台使用者管理（Step 5f） | `false` |
| `GITHUB_TOKEN`、`GITHUB_REPO` | 聊天建立「交接 Issue」的 token 與 `owner/repo` | — |
| `IT_TICKET_GITHUB_ENABLED`、`IT_TICKET_GITHUB_REPO`、`IT_TICKET_GITHUB_TOKEN` | IT 工單同步建立 GitHub Issue（Step 5e） | 關閉 |
| `GITHUB_SYNC_ENABLED`（及 `GITHUB_PERSONAL_ACCESS_TOKEN`、`GITHUB_REPOSITORY_OWNER`、`GITHUB_REPOSITORY_NAME`） | 定期把 Commit／PR／Issue 同步進知識庫 | 關閉 |
| `APP_AUDIT_RETENTION_DAYS` | 操作紀錄保留天數 | `45` |
| `APP_ALERTS_CRON` | 停滯提醒排程 | 平日 09:30（Asia/Taipei） |

加權回報量的係數（高 1.5／中 1.0／低 0.7，卡關 ×1.2）可用 `app.metrics.weight.*` 調整，說明見 [Step 5d](./docs/progress/step5d-weighted-volume.md)。

## 驗證與測試

```powershell
# 後端（目前 354 個測試）
cd demo
.\mvnw.cmd clean test

# 前端
cd my-ai-ui
npm run build
npm run lint
```

**評測**：`demo/scripts/` 有 Ground Truth（20 題）與意圖分類評測腳本，需先啟動後端；結果寫入 `demo/target/`。

```powershell
cd demo
.\scripts\evaluate-ground-truth.ps1
.\scripts\evaluate-intent-accuracy.ps1
```

先前一次基準結果：Ground Truth 連線成功率 100%（17/17）、嚴格語意符合 82.4%、折半計分合格 85.3%、平均回應 1.1–1.7 秒；意圖分類 100%（13/13）。實際數字會隨模型、資料與 API 狀態變動，請以重新執行的結果為準。

## 文件導覽

| 想知道… | 看這裡 |
|---|---|
| 每個 Step 做了什麼、怎麼測、實測截圖 | [`docs/progress/`](./docs/progress/)（`step1a` … `step5f`） |
| 尚待團隊或老師回覆的問題與決議 | [`docs/progress/open-questions.md`](./docs/progress/open-questions.md) |
| Step 1 之前的手動測試截圖 | [`docs/progress/before-step1-tests.md`](./docs/progress/before-step1-tests.md) |
| 正式上線時外部服務如何換成地端 | [`docs/deployment/production-replacement.md`](./docs/deployment/production-replacement.md) |
| 雲端 staging 部署 | [`docs/deployment/staging.md`](./docs/deployment/staging.md) |
| 後端 RAG、GitHub MCP、SQL 與評測細節 | [`demo/README.md`](./demo/README.md) |
| 前端說明 | [`my-ai-ui/README.md`](./my-ai-ui/README.md) |

## 疑難排解

- **前端空白或一直載入**：確認開的是 `http://localhost:5173/`，`npm run dev` 仍在執行。
- **聊天出現連線錯誤**：確認後端在 8080 執行、`GOOGLE_API_KEY` 有效、Qdrant 可連線，且前端來源與 `APP_CORS_ALLOWED_ORIGIN` 一致。
- **登入後說沒有權限／查不到自己的日報**：帳號缺少 `roles` claim，或沒有對應的日報作者姓名；改角色後要重新登入。
- **改了環境變數沒有效果**：環境變數要在啟動後端的同一個 PowerShell 視窗設定，改完需重啟後端。
- **回答缺少資料**：檢查後端日誌、Gemini 配額、Qdrant 連線與是否做過首次匯入。
- 不要用瀏覽器網址列直接開 `/api/v1/chat/query`（那會送出 GET，聊天 API 只接受 POST）。

## 目前已知限制

- 對話記憶與待確認草稿存在後端記憶體，重啟或重新部署後會清除。
- 預設資料庫是本機 H2 檔案，正式上線需換成外部資料庫並做備份。
- 展示資料皆為 AI 模擬資料。
- 後台管理停用時（預設），ADMIN 畫面會顯示「尚未啟用」。
