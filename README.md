# SDLC AI Chatbot

以 React、Spring Boot 4、Google Gemini 與 Qdrant 建置的 AI 問答系統。前端提供聊天介面，後端依問題意圖檢索權威知識文件、工作日報或 GitHub SDLC 事件，再回傳答案與意圖標籤。

## 專案結構

- `my-ai-ui/`：React、TypeScript、Vite 前端
- `demo/`：Spring Boot 後端與聊天 API
- `demo/scripts/`：Ground Truth 與意圖分類評測腳本
- [後端詳細文件](./demo/README.md)：RAG、Qdrant 匯入、SQL、GitHub MCP 與評測設定
- [前端設定](./my-ai-ui/README.md)：Firebase Web App 與本機啟動

## 環境需求

- Java 17+
- Maven 3.8+；或直接使用 `demo/mvnw`／`demo/mvnw.cmd`
- Docker / Docker Desktop
- Node.js 20.19+ 或 22.12+、npm
- PowerShell 5.1+ / PowerShell 7+，或 bash
- Google Gemini API Key
- 選用：Ollama（`local` profile 使用 `qwen2.5:7b` 與 `bge-m3`）
- 選用：GitHub Personal Access Token 與 `npx`（GitHub MCP／事件同步）

## 快速啟動

### 啟動 Qdrant

第一次使用：

```bash
docker run -d --name qdrant-dev -p 6333:6333 -p 6334:6334 qdrant/qdrant:v1.18.0
```

若已有名為 `qdrant-dev` 的容器：

```bash
docker start qdrant-dev
```

以下啟動步驟統一使用 `qdrant-dev`。若先前已用其他名稱建立 Qdrant（例如舊版文件的 `qdrant-dev-v1-18`），請直接啟動該容器並替換後續指令中的名稱，不要同時啟動兩個。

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

後端預設監聽 http://localhost:8080。初次啟動會依設定匯入知識文件與日報；啟動時需能連線至 Gemini API 與 Qdrant。

GitHub MCP 整合為選用功能。若要啟用，請另外設定 `GITHUB_PERSONAL_ACCESS_TOKEN`、`GITHUB_REPOSITORY_OWNER`、`GITHUB_REPOSITORY_NAME`；自動同步則需設定 `GITHUB_SYNC_ENABLED=true`。請勿將 API key 或 token 寫入程式碼或提交至 Git。

> 使用 `local` profile 時，後端會改用 Ollama，請先確認 Ollama 已啟動並下載 `qwen2.5:7b`、`bge-m3`。此 profile 使用另一組 `*_ollama_bge_m3` collection，切換 profile 後需重新匯入資料。若日誌出現 Gemini 或 `generativelanguage.googleapis.com`，表示目前不是以 `local` profile 啟動。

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

後端預設只允許 `http://localhost:5173` 跨來源存取。若前端改用其他 origin（包含不同 port），請設定 `APP_CORS_ALLOWED_ORIGIN`，不需要修改程式碼。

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

Windows PowerShell 可改用：

```powershell
cd demo
.\mvnw.cmd test
```

## 疑難排解

- **前端頁面空白或一直載入**：確認開啟的是 `http://localhost:5173/`，Vite 終端機仍在執行，且遠端／容器環境已轉發 port `5173`。
- **聊天送出後連線錯誤**：確認後端在 port `8080` 執行、Qdrant 可連線，並確認 `GOOGLE_API_KEY` 有效（使用 `local` profile 時則確認 Ollama）。前端 origin 也需與 `APP_CORS_ALLOWED_ORIGIN` 一致。
- **Qdrant 連接埠被占用**：先以 `docker ps` 確認既有容器，使用 `docker start <容器名稱>`，不要重複執行 `docker run`。
- **`local` profile 回覆失敗**：確認 Ollama 已啟動、已下載 `qwen2.5:7b` 與 `bge-m3`，且使用對應的 `*_ollama_bge_m3` collection；切換 profile 後需重新匯入資料。
- **API 回傳 401／403**：401 通常代表缺少或無效的 Firebase ID Token；403 通常代表角色權限不足。
- **bash 出現 `export:GITHUB_TOKEN: command not found`**：將快速啟動區塊中的 `export:` 改成 `export`。
- **回答缺少資料或呼叫失敗**：檢查後端日誌、Gemini API 配額、Qdrant 連線及初次資料匯入狀態。

## RAG 檢索與回答行為

- 系統使用獨立的 Qdrant collections 儲存權威知識文件、同仁工作日報及 GitHub SDLC 事件。
- 問題由意圖分類器路由至 `ENVIRONMENT_DOC`（環境文件）、`DAILY_STATUS`（歷史日報）、`GITHUB_SDLC`（GitHub 事件）或 `GENERAL_CHAT`。同一問題也可能同時命中多個資料類別；API 會以 `intent` 回傳主要意圖，並以 `intents` 回傳完整標籤。
- 單一 `ENVIRONMENT_DOC` 問題檢索權威文件；單一 `DAILY_STATUS` 問題檢索日報；同時涉及兩者時會同時檢索；`GENERAL_CHAT` 不執行向量檢索。
- 若日報與權威文件資訊衝突，現行環境設定與 SOP 以權威文件為準；日報只代表歷史工作紀錄。例如日報中的測試機 IP 可能是 `192.168.1.100`，而權威文件記載的現行 IP 是 `192.168.1.105`。
- `GITHUB_SDLC` 問題會檢索權威文件、日報及 GitHub 事件。環境設定與 SOP 以權威文件為準；Commit、PR、Issue 與討論紀錄則以 GitHub 事件為依據。
- 後端首次啟動時會依 `APP_INGESTION_ENABLED` 匯入資料，預設 profile 為 `true`（`staging` profile 預設為 `false`）。權威文件來源為 `demo/src/main/resources/Data/knowledge_docs.json`；日報向量資料與 SQL 任務統計共用 `demo/src/main/resources/Data/simulated_company_reports.json`，目前包含 162 筆日報；舊版 `mock_daily_reports.json` 不再作為日報向量來源。`APP_INGESTION_LIMIT` 可限制匯入筆數，`0` 表示全量。資料已匯入後，後續啟動可設定 `APP_INGESTION_ENABLED=false` 跳過重複匯入；若更新資料或需要重寫 `role_access` 標籤，再開啟一次即可。
- 預設 collections 為 `department_knowledge_docs_gemini_embedding_001`、`department_daily_reports_gemini_embedding_001` 與 `github_sdlc_events`。可分別使用 `QDRANT_KNOWLEDGE_DOCS_COLLECTION`、`QDRANT_DAILY_REPORTS_COLLECTION`、`QDRANT_GITHUB_EVENTS_COLLECTION` 覆寫。
- Qdrant 連線預設使用 `QDRANT_HOST=localhost`、`QDRANT_PORT=6334`；首次建立 collection 的設定由 `QDRANT_INIT_SCHEMA` 控制，預設為 `true`。
- 預設聊天模型為 `gemini-3.5-flash-lite`；可用 `GEMINI_CHAT_MODEL` 覆寫，切換後需重新啟動後端。
- 日報檢索會套用 `role_access` 篩選：`DEVELOPER` 可檢索 `DEVELOPER`／`PUBLIC` 日報，`MANAGER` 可檢索 `MANAGER`／`DEVELOPER`／`PUBLIC` 日報。若先前已匯入的日報沒有 `role_access` 標籤，請開啟一次 `APP_INGESTION_ENABLED=true` 重新匯入。

## GitHub MCP 整合（選用）

Node.js 與 `npx` 必須安裝在啟動 Spring Boot 的環境中。預設會以 `npx -y @modelcontextprotocol/server-github` 啟動 GitHub MCP Server。

快速啟動區塊使用 `GITHUB_TOKEN` 與 `GITHUB_REPO`（`owner/repository`），可用於 GitHub MCP 與交接 Issue。若要啟用 GitHub 事件同步，另外需要 `GITHUB_REPOSITORY_OWNER` 與 `GITHUB_REPOSITORY_NAME`；也可使用 `GITHUB_PERSONAL_ACCESS_TOKEN` 作為 token。PAT 權限需符合目標 repository 的讀取需求；若要建立交接 Issue，需具備 Issues 寫入權限。請勿將 token 寫入程式碼或提交至版本控制。MCP 啟動命令及套件可分別以 `GITHUB_MCP_COMMAND`、`GITHUB_MCP_PACKAGE` 覆寫。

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
export FIREBASE_ID_TOKEN="由已登入的 Firebase 使用者取得的 ID Token"
curl -X POST http://localhost:8080/api/v1/chat/query \
  -H 'Content-Type: application/json' \
  -H "Authorization: Bearer ${FIREBASE_ID_TOKEN}" \
  -d '{"message":"哪個 PR 修復登入問題？","filters":{"eventType":"pull_request","state":"merged","label":"bug"}}'
```

## 基準評測

Ground Truth 與意圖分類評測腳本位於 `demo/scripts/`，測試資料分別位於 `demo/src/main/resources/Data/ground_truth_testset.json` 與 `demo/src/main/resources/Data/intent_testset.json`。目前 Ground Truth 測試集有 28 題（25 題支援、3 題未支援：TC-005、TC-012、TC-013），意圖測試集有 28 題。

評測腳本需要 `EVAL_TOKEN`（Firebase ID Token）。下列 PowerShell 命令請在 `demo` 目錄執行；測試前須先啟動後端：

```powershell
$env:EVAL_TOKEN="由已登入的 Firebase 使用者取得的 ID Token"
.\scripts\evaluate-ground-truth.ps1 -TestIds TC-001
.\scripts\evaluate-ground-truth.ps1
.\scripts\evaluate-intent-accuracy.ps1
```

評測結果會儲存在 `demo/target/`。意圖評測可用 `-TestIds INT-001,INT-007` 選擇題目，並以 `-ModelLabel gemini-3.5-flash-lite` 標註模型；預設每題間隔 20 秒以降低 API RPM 壓力。若要切換聊天模型，請先以新的 `GEMINI_CHAT_MODEL` 值重啟後端。實際結果會隨模型、資料與 API 狀態變動，請以重新執行評測的結果為準。
