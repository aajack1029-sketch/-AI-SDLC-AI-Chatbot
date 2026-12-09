# Daily Report RAG AI Chatbot POC

本專案為基於 SDLC（軟體開發生命週期）脈絡開發之「工作日報 AI 檢索問答系統」，結合 Spring Boot 3、Qdrant 向量資料庫與 Google Gemini API，實現高精準度之 RAG (Retrieval-Augmented Generation) 語意問答。

## 🛠️ 環境需求 (Prerequisites)

- **Java**: 17 +
- **Maven**: 3.8+ (專案內建 `mvnw` wrapper)
- **Docker / Docker Desktop**: 用於執行 Qdrant Vector Database
- **PowerShell**: Windows PowerShell 5.1 / PowerShell 7+
- **Google Gemini API Key**: 支援 Gemini API 之金鑰

---

## 🚀 快速啟動與測試步驟 (Execution Guide)

步驟1:啟動 Qdrant 向量資料庫 (Docker)
開啟終端機執行以下指令啟動 Qdrant 容器：
```powershell
docker run -d --name qdrant-dev-v1-18 -p 6333:6333 -p 6334:6334 qdrant/qdrant:v1.18.0

步驟 2：設定環境變數並啟動 Spring Boot 後端
在專案根目錄開啟 PowerShell 視窗，先進入 `demo`，再設定 API Key 與 Firebase JWT issuer 並啟動服務：
【首次啟動】（自動將 70 筆日報寫入向量庫）
```powershell
cd demo
$env:GOOGLE_API_KEY="你的_GEMINI_API_KEY"
$env:FIREBASE_PROJECT_ID="sdlc-ai-chatbot-e017d"
$env:JWT_ISSUER_URI="https://securetoken.google.com/$env:FIREBASE_PROJECT_ID"
.\mvnw.cmd spring-boot:run
```

【後續啟動】（跳過向量重複寫入，加速啟動速度）
```powershell
cd demo
$env:GOOGLE_API_KEY="你的_GEMINI_API_KEY"
$env:FIREBASE_PROJECT_ID="sdlc-ai-chatbot-e017d"
$env:JWT_ISSUER_URI="https://securetoken.google.com/$env:FIREBASE_PROJECT_ID"
$env:APP_INGESTION_ENABLED="false"
$env:GEMINI_CHAT_MODEL="gemini-3.5-flash-lite"  
.\mvnw.cmd spring-boot:run
```

->$env:GEMINI_CHAT_MODEL：這個可以看看自己的RPM來去更改，如果已經達到流量限制，只要是Category:Text-out models的，都可以使用。

伺服器啟動成功後，預設監聽於 http://localhost:8080。

日報檢索會先依已驗證的 Firebase 角色套用 `role_access` 篩選，再取最多 8 筆候選文件（相似度門檻 0.55）。開啟此權限篩選後，首次部署必須至少啟用一次 `APP_INGESTION_ENABLED=true`，將日報的存取標籤寫入 Qdrant；之後才可關閉匯入。DEVELOPER 可檢索 `DEVELOPER`／`PUBLIC` 日報，MANAGER 可檢索 `MANAGER`／`DEVELOPER`／`PUBLIC` 日報。

步驟 3：執行 Ground Truth 基準測試 (Benchmark Test)
開啟第二個 PowerShell 視窗，執行自動化評測腳本：
【單題驗證 (TC-001)】
```powershell
& "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -ExecutionPolicy Bypass -File ".\scripts\evaluate-ground-truth.ps1" -TestIds TC-001

【完整 Ground Truth 測試集】
```powershell
& "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -ExecutionPolicy Bypass -File ".\scripts\evaluate-ground-truth.ps1"

評測結果將自動儲存於 target/ground-truth-results-*.json。

📊 基準測試評測成果 (Benchmark Results)
基於 20 題 Ground Truth 測試集（17 題支援案例 + 3 題進階擴充跳過案例）：

API 連線成功率：100%（17/17 題成功回傳，0 次 429/5xx 錯誤）

嚴格語意完全符合：82.4% (14/17 題)

折半計分合格率：85.3% (14.5/17 題)

平均 API 響應時間：1.1 秒 ~ 1.7 秒
# SDLC AI Chatbot

以 React、Spring Boot、Google Gemini 與 Qdrant 建置的 AI 問答系統。前端提供聊天介面，後端依問題意圖檢索權威知識文件、工作日報或 GitHub SDLC 事件，再回傳答案與意圖標籤。

## 專案結構

- `my-ai-ui/`：React、TypeScript、Vite 前端
- `demo/`：Spring Boot 後端與聊天 API
- [後端詳細文件](./demo/README.md)：RAG、Qdrant 匯入、GitHub MCP 與評測設定

## 環境需求

- Node.js 與 npm
- Java 17+
- Qdrant（預設 gRPC `localhost:6334`；HTTP 管理介面預設 `localhost:6333`）
- Google Gemini API Key

如需使用 GitHub SDLC 事件同步，另需 Node.js／`npx`、GitHub Personal Access Token，以及目標 repository 的 owner/name。

## 啟動完整流程

前端與後端需在不同終端機執行。第一次使用時，先啟動 Qdrant：

```bash
docker run -d --name qdrant-dev -p 6333:6333 -p 6334:6334 qdrant/qdrant:v1.18.0
```

如果已有名為 `qdrant-dev` 的容器，請改為啟動既有容器：

```bash
docker start qdrant-dev
```

### 1. 設定並啟動後端

在終端機 A：

```bash
cd demo
export GOOGLE_API_KEY="你的_GEMINI_API_KEY"
export FIREBASE_PROJECT_ID="sdlc-ai-chatbot-e017d"
export JWT_ISSUER_URI="https://securetoken.google.com/${FIREBASE_PROJECT_ID}"
export:GITHUB_TOKEN="你的真實PAT"
export:GITHUB_REPO="aajack1029-sketch/-AI-SDLC-AI-Chatbot"
./mvnw spring-boot:run
```

Windows PowerShell 可使用：

```powershell
cd demo
$env:GOOGLE_API_KEY = "你的_GEMINI_API_KEY"
$env:FIREBASE_PROJECT_ID = "sdlc-ai-chatbot-e017d"
$env:JWT_ISSUER_URI = "https://securetoken.google.com/$env:FIREBASE_PROJECT_ID"
$env:GITHUB_TOKEN="你的真實PAT"
$env:GITHUB_REPO="aajack1029-sketch/-AI-SDLC-AI-Chatbot"
.\mvnw.cmd spring-boot:run
```
在測試的時候可以用下面這個來啟動後端。
```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"
```
後端預設監聽 `http://localhost:8080`。初次啟動會依設定匯入知識文件與日報；啟動時需能連線至 Gemini API 與 Qdrant。

GitHub MCP 整合為選用功能。若要啟用，請另外設定 `GITHUB_PERSONAL_ACCESS_TOKEN`、`GITHUB_REPOSITORY_OWNER`、`GITHUB_REPOSITORY_NAME`；自動同步則需設定 `GITHUB_SYNC_ENABLED=true`。請勿將 API key 或 token 寫入程式碼或提交至 Git。

### 2. 啟動前端

在終端機 B：

```bash
cd my-ai-ui
npm install
npm run dev
```

開啟 Vite 顯示的網址，預設為 <http://localhost:5173/>。`dev` 指令會使用 `--host 0.0.0.0`，以支援容器或遠端開發環境的連接埠轉發；在 VS Code Dev Containers 中，若本機瀏覽器無法連線，請確認 Ports 面板已轉發 `5173`。

聊天介面會將問題以 `POST` 傳送至 `http://localhost:8080/api/v1/chat/query`，並附上 Firebase ID Token 與每個分頁、每位登入者各自的 `conversationId`。介面可切換已授權的角色，也提供環境文件、工作日報及 GitHub Issue 的快速情境；GitHub 情境會附帶 `filters`，其他情境依問題意圖檢索。

### 3. 確認 API

聊天 API 僅接受 `POST`。例如：

```bash
export FIREBASE_ID_TOKEN="由已登入的 Firebase 使用者取得的 ID Token"
curl -X POST http://localhost:8080/api/v1/chat/query \
  -H 'Content-Type: application/json' \
  -H "Authorization: Bearer ${FIREBASE_ID_TOKEN}" \
  -d '{"message":"測試機 IP 是多少？","conversationId":"8df87c7e-41f0-4b6f-8ddd-b3447b58842c"}'
```

後端會驗證 Firebase ID Token 的簽章、issuer、audience 與角色，並從已驗證 JWT 的 `sub` 取得 Firebase UID；不使用請求本文的 `role`、email 或自行解析未驗證的 Token 作為身分。對話記憶 key 由 Firebase UID 與 `conversationId` 組成，因此不同使用者即使提交相同 UUID，也不會共用記憶。`conversationId` 應在同一段對話的後續請求中保持不變；React UI 會在每個登入者的分頁建立 UUID。若省略 ID，後端會建立單次請求專用的 ID，不會延續前文。

聊天記憶使用 Spring AI `MessageWindowChatMemory`，只保留最近 10 則訊息並存於後端記憶體；後端重啟後記憶會清除，且目前不跨分頁或瀏覽器重新整理保存 ID。成功時會回傳 `answer`、主要意圖 `intent`、完整意圖清單 `intents` 與檢索來源 `references`（來源標籤、實際文件標題與編號、日報編號，以及可用的 URL）。回答內部資料時也會列出 Context 中支持答案的來源識別碼，例如權威文件 `DOC-ENV-TEST-SERVER-001` 或日報 `REP-20261006-01`；聊天訊息下方會顯示對應來源。不要以瀏覽器直接開啟 `/api/v1/chat/query` 測試，因為瀏覽器網址列會送出 `GET`；也不要期待後端根網址 `http://localhost:8080/` 顯示 React 頁面，前端和後端是分開啟動的服務。

後端目前只允許 `http://localhost:5173` 跨來源存取。若前端改用其他 origin（包含不同 port），請同步更新 `ChatController` 的 `@CrossOrigin` 設定。

聊天 API 回應包含 `status`。`SUCCESS` 表示正常處理，`GUARDRAIL_BLOCKED` 表示輸入遭安全防護攔截，`RBAC_DENIED` 表示權限不足，`VALIDATION_ERROR` 表示請求內容無效，`ERROR` 表示服務處理失敗。前端不應將缺少或未知的狀態視為成功。

## 驗證與測試

前端 TypeScript 檢查與 production build：

```bash
cd my-ai-ui
npm run build
npm run lint
```

後端測試：

```bash
cd demo
./mvnw test
```

## 疑難排解

- **前端頁面空白或一直載入**：確認開啟的是 `http://localhost:5173/`，Vite 終端機仍在執行，且遠端／容器環境已轉發 port `5173`。
- **聊天送出後連線錯誤**：確認後端在 port `8080` 執行、`GOOGLE_API_KEY` 有效、Qdrant 可連線，並確認前端 origin 與 CORS 設定一致。
- **瀏覽器 Console 沒有訊息**：不代表 React 沒載入；請在 DevTools 的 Network 檢查文件、`main.tsx`、`App.tsx` 是否成功載入。
- **回答缺少資料或呼叫失敗**：檢查後端日誌、Gemini API 配額、Qdrant 連線及初次資料匯入狀態。

## RAG 檢索與回答行為

- 系統使用獨立的 Qdrant collections 儲存權威知識文件、同仁工作日報及 GitHub SDLC 事件。
- 問題由意圖分類器路由至 `ENVIRONMENT_DOC`（環境文件）、`DAILY_STATUS`（歷史日報）、`GITHUB_SDLC`（GitHub 事件）或 `GENERAL_CHAT`。同一問題也可能同時命中多個資料類別；API 會以 `intent` 回傳主要意圖，並以 `intents` 回傳完整標籤。
- 單一 `ENVIRONMENT_DOC` 問題檢索權威文件；單一 `DAILY_STATUS` 問題檢索日報；同時涉及兩者時會同時檢索；`GENERAL_CHAT` 不執行向量檢索。
- 若日報與權威文件資訊衝突，現行環境設定與 SOP 以權威文件為準；日報只代表歷史工作紀錄。例如日報中的測試機 IP 可能是 `192.168.1.100`，而權威文件記載的現行 IP 是 `192.168.1.105`。
- `GITHUB_SDLC` 問題會檢索權威文件、日報及 GitHub 事件。環境設定與 SOP 以權威文件為準；Commit、PR、Issue 與討論紀錄則以 GitHub 事件為依據。
- 後端首次啟動時會依 `APP_INGESTION_ENABLED` 匯入資料。權威文件來源為 `demo/src/main/resources/Data/knowledge_docs.json`；日報向量資料與 SQL 任務統計共用 `demo/src/main/resources/Data/simulated_company_reports.json`，舊版 `mock_daily_reports.json` 不再作為日報向量來源。
- 預設 collections 為 `department_knowledge_docs_gemini_embedding_001`、`department_daily_reports_gemini_embedding_001` 與 `github_sdlc_events`。可分別使用 `QDRANT_KNOWLEDGE_DOCS_COLLECTION`、`QDRANT_DAILY_REPORTS_COLLECTION`、`QDRANT_GITHUB_EVENTS_COLLECTION` 覆寫；日報 collection 也支援舊有的 `QDRANT_COLLECTION` 設定。
- Qdrant 連線預設使用 `QDRANT_HOST=localhost`、`QDRANT_PORT=6334`；首次建立 collection 的設定由 `QDRANT_INIT_SCHEMA` 控制，預設為 `true`。

## GitHub MCP 整合（選用）

Node.js 與 `npx` 必須安裝在啟動 Spring Boot 的環境中。預設會以 `npx -y @modelcontextprotocol/server-github` 啟動 GitHub MCP Server。設定以下環境變數以連線至目標 repository：

```bash
export GITHUB_PERSONAL_ACCESS_TOKEN="你的_GITHUB_PAT"
export GITHUB_REPOSITORY_OWNER="你的_GITHUB_組織或帳號"
export GITHUB_REPOSITORY_NAME="你的_REPOSITORY"
```

PAT 權限需符合目標 repository 的讀取需求；請勿將 token 寫入程式碼或提交至版本控制。MCP 啟動命令及套件可分別以 `GITHUB_MCP_COMMAND`、`GITHUB_MCP_PACKAGE` 覆寫。

GitHub 自動同步預設關閉。設定 `GITHUB_SYNC_ENABLED=true` 後，服務會在啟動 15 秒後進行首次同步，之後預設每 15 分鐘同步一次；可用 `GITHUB_SYNC_INTERVAL_MS`（毫秒）調整頻率。同步需要 MCP 提供 Commit、PR、Issue 與 PR 留言工具；若沒有 Issue 留言工具，系統會以 GitHub REST API 讀取 Issue 留言。同步失敗會記錄錯誤並在下一輪排程重試。`GITHUB_SYNC_PAGE_SIZE` 可設定每種清單每頁筆數（1–100，預設 100），`QDRANT_GITHUB_EVENTS_COLLECTION` 可設定事件 collection（預設 `github_sdlc_events`）。

Linux / macOS 啟用同步的範例（在 `demo` 目錄執行）：

```bash
export GOOGLE_API_KEY="你的_GEMINI_API_KEY"
export GITHUB_PERSONAL_ACCESS_TOKEN="你的_GITHUB_PAT"
export GITHUB_REPOSITORY_OWNER="你的_GITHUB_組織或帳號"
export GITHUB_REPOSITORY_NAME="你的_REPOSITORY"
export GITHUB_SYNC_ENABLED=true
./mvnw spring-boot:run
```

PowerShell 請在啟動 `.\mvnw.cmd spring-boot:run` 前設定相同變數，例如 `$env:GITHUB_SYNC_ENABLED="true"`。

GitHub 事件包含 `event_type`、`event_date`、`repository`、`author`、`state`、`labels`、`number` 等可篩選 metadata，也保留事件間的 references 與來源 URL。聊天 API 可選擇傳入 `filters`，套用 GitHub payload 篩選；一旦提供 filters，該次請求只查詢 GitHub 事件，不會以日報或知識文件補答案。不提供 filters 時，維持依意圖進行多來源檢索。可用欄位為 `eventType`、`repository`、`author`、`state`、`label`、`number`、`referenceType`、`referenceId`。例如：

```bash
curl -X POST http://localhost:8080/api/v1/chat/query \
  -H 'Content-Type: application/json' \
  -d '{"message":"哪個 PR 修復登入問題？","role":"DEVELOPER","filters":{"eventType":"pull_request","state":"merged","label":"bug"}}'
```

## 基準評測

Ground Truth 與意圖分類評測腳本位於 `demo/scripts/`，測試資料分別位於 `demo/src/main/resources/Data/ground_truth_testset.json` 與 `demo/src/main/resources/Data/intent_testset.json`。下列 PowerShell 命令請在 `demo` 目錄執行；測試前須先啟動後端：

```powershell
.\scripts\evaluate-ground-truth.ps1 -TestIds TC-001
.\scripts\evaluate-ground-truth.ps1
.\scripts\evaluate-intent-accuracy.ps1
```

評測結果會儲存在 `demo/target/`。意圖評測可用 `-TestIds INT-001,INT-007` 選擇題目，並以 `-ModelLabel gemini-3.1-flash-lite` 標註模型；預設每題間隔 20 秒以降低 API RPM 壓力。若要切換聊天模型，請先以新的 `GEMINI_CHAT_MODEL` 值重啟後端。

專案 README 曾記錄一組基準結果：Ground Truth API 連線成功率 100%（17/17）、嚴格語意符合率 82.4%（14/17）、折半計分合格率 85.3%（14.5/17）、平均 API 回應時間 1.1–1.7 秒，以及意圖分類準確率 100%（13/13）。實際結果會隨模型、資料與 API 狀態變動，請以重新執行評測的結果為準。
