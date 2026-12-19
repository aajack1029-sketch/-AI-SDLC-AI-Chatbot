# Daily Report RAG AI Chatbot POC

本專案為基於 SDLC（軟體開發生命週期）脈絡開發之智慧工作協作平台，結合 Spring Boot 4.1.1、Spring AI 2.0.1、React 19、TypeScript 6、Vite 8、Qdrant、H2 SQL、Google GenAI 與 Ollama，提供 RAG 知識檢索、工作日報、GitHub SDLC 事件及新人導引等功能。版本依 `demo/pom.xml`、`demo/.mvn/wrapper/maven-wrapper.properties`、`my-ai-ui/package.json` 與 `my-ai-ui/package-lock.json` 核對。專案中的公司日報、政策及新人 SOP 為模擬／開發資料，並非真實企業營運資料。

## 🛠️ 環境需求 (Prerequisites)

- **Java**: 17 +
- **Maven**: 使用專案內 Maven Wrapper 3.9.16（不必依賴全域 Maven）
- **Docker / Docker Desktop**: 用於執行 Qdrant Vector Database
- **Node.js / npm**: Node.js 20.19.0 以上（20.x），或 22.12.0 以上；版本需求依 lockfile 中 Vite 8.3.4 與 `@vitejs/plugin-react` 6.1.2 的 engines 設定
- **PowerShell**: Windows PowerShell 5.1 / PowerShell 7+
- **Google Gemini API Key**: 支援 Gemini API 之金鑰

---
## ✨ 核心架構亮點 (Key Features)

1. **雙 Collection 隔離架構 (Dual-Collection Search)**：
   - 將 **權威知識庫文件 (`department_knowledge_docs`)** 與 **同仁工作日報 (`department_daily_reports`)** 獨立儲存。
   - **衝突優先調和**：環境與部署類問題僅檢索權威文件；若日報與文件資訊衝突（如過期 IP），系統嚴格以權威文件為準。
2. **LLM 多標籤意圖分類器 (Multi-label Intent Classification)**：
   - 問題可路由至 `ENVIRONMENT_DOC`（環境文件）、`DAILY_STATUS`（日報進度）或 `GITHUB_SDLC`（GitHub Commit、PR、Issue 與討論紀錄）；內部資料類別也支援多標籤。
3. **GitHub MCP Client**：
   - Spring Boot 透過 `ProcessBuilder` 啟動 GitHub MCP Server，使用 stdio JSON-RPC 初始化並列出/呼叫 MCP Tools。
   - PAT 只透過子程序環境變數傳入；可定期透過 MCP 同步 Commit、PR、Issue 與討論留言至 `github_sdlc_events` collection，供聊天檢索。
4. **GitHub 交接工單工具**：
   - `SdLcActionTools` 透過 GitHub Issues API 建立交接 Issue，要求明確確認，並回傳實際 Issue 編號與連結。
   - 工具已掛載至 `ChatAssistantService` 的 `ChatClient`；只有使用者明確確認並提供接手人的 GitHub 使用者名稱時才會建立。
5. **自動化評測體系 (Automated Benchmark)**：
   - 提供 PowerShell 自動化腳本，針對 Ground Truth 測試集與意圖分類準確率進行量化評測。

---

## 🚀 快速啟動與測試步驟（Windows PowerShell）

以下命令依目前程式實際讀取的設定整理。Qdrant、後端及前端請分別使用不同的終端機視窗。一般本機啟動使用預設 profile；`staging` profile 是雲端設定，不要為了本機 Qdrant 而直接啟用它。

### 步驟 1：啟動 Qdrant

第一次建立容器：

```powershell
docker run -d --name qdrant-dev -p 6333:6333 -p 6334:6334 qdrant/qdrant:v1.18.0
```

若容器已建立但停止：

```powershell
docker start qdrant-dev
```

後端預設連線至 Qdrant gRPC `localhost:6334`；HTTP 管理介面為 `localhost:6333`。

### 步驟 2：設定並啟動後端（Google GenAI）

在第二個 PowerShell 視窗，從 repository 根目錄進入 `demo`。將下列 Firebase 專案 ID 與 Google API Key 換成你自己的值：

```powershell
cd .\demo

$firebaseProjectId = "你的_FIREBASE_PROJECT_ID"
$googleApiKey = "你的_GOOGLE_GENAI_API_KEY"

$env:SPRING_AI_MODEL_CHAT = "google-genai"
$env:SPRING_AI_MODEL_EMBEDDING = "none"
$env:SPRING_AI_GOOGLE_GENAI_API_KEY = $googleApiKey
$env:APP_EMBEDDING_API_KEY = $googleApiKey

$env:SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI = "https://securetoken.google.com/$firebaseProjectId"
$env:APP_SECURITY_JWT_AUDIENCE = $firebaseProjectId
$env:APP_SECURITY_JWT_JWK_SET_URI = "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com"

.\mvnw.cmd spring-boot:run
```

上述環境變數分別對應程式中的 Google GenAI Chat 模型選擇、Google GenAI API Key、`app.embedding.api-key`、JWT issuer、JWT audience 與 Firebase JWK Set URI。請勿將 API Key 寫入程式碼或提交至 Git。

後端預設監聽 `http://localhost:8080`。聊天及受保護 API 需要 Firebase ID Token；前端登入後會自動附上 Bearer Token。Firebase Web App 前端設定請參閱 `my-ai-ui/README.md`。

### 可選：使用 Ollama 本機模型

若要使用 `local` profile，請先啟動 Ollama，並下載 `qwen2.5:7b` 與 `bge-m3`。`application-local.properties` 已設定以 Ollama 作為聊天與 Embedding 模型，無須設定 Google API Key：

```powershell
cd .\demo

$firebaseProjectId = "你的_FIREBASE_PROJECT_ID"
$env:SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI = "https://securetoken.google.com/$firebaseProjectId"
$env:APP_SECURITY_JWT_AUDIENCE = $firebaseProjectId
$env:APP_SECURITY_JWT_JWK_SET_URI = "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com"

$env:SPRING_PROFILES_ACTIVE = "local"
.\mvnw.cmd spring-boot:run
```
> Windows PowerShell 提醒：不要寫成 `-Dspring-boot.run.profiles=local`。PowerShell 與 `mvnw.cmd` 會把 `-D…=local` 拆成多個參數（出現 `Unknown lifecycle phase ".run.profiles=local"`），或讓設定沒有生效（出現找不到 `EmbeddingModel` 的錯誤）。請用環境變數 `SPRING_PROFILES_ACTIVE`；測完後用 `Remove-Item Env:SPRING_PROFILES_ACTIVE` 清掉，避免下次啟動 Gemini 版時還帶著 `local`。


`local` profile 的 Qdrant collection 使用 Ollama／BGE-M3 專用名稱，與 Gemini embedding collection 分開。此 profile 的 `APP_ADMIN_ENABLED` 預設為 `true`；若本次不測試後台管理功能，可先設定 `$env:APP_ADMIN_ENABLED = "false"`。

### 步驟 3：啟動 React 前端

在另一個 PowerShell 視窗，從 repository 根目錄執行：

```powershell
cd .\my-ai-ui
Copy-Item .env.example .env
notepad .env
npm ci
npm run dev
```

在 `.env` 填入 Firebase Web App 的 `VITE_FIREBASE_API_KEY`、`VITE_FIREBASE_AUTH_DOMAIN`、`VITE_FIREBASE_PROJECT_ID`、`VITE_FIREBASE_APP_ID`，並確認 API URL 指向本機後端。`VITE_*` 變數會編入瀏覽器 bundle；不可放入 Firebase Admin service account、Gemini API Key、GitHub Token 或其他伺服器祕密。詳細設定請參閱 `my-ai-ui/README.md`。

Vite 預設網址為 `http://localhost:5173`。請使用終端機顯示的網址開啟前端；`http://localhost:8080/` 是後端服務，不是 React 頁面。

**第二次啟動前端：**
```powershell
cd .\my-ai-ui
npm run dev
```

### 步驟 4：資料匯入開關與首次啟動

目前不同資料來源由不同載入器管理：

| 環境變數 | 預設值 | 實際控制內容 |
|---|---:|---|
| `APP_INGESTION_ENABLED` | `true` | 權威知識文件與模擬日報寫入 Qdrant |
| `APP_INGESTION_LIMIT` | `0` | Qdrant 日報匯入上限；`0` 表示全部 |
| `APP_SQL_IMPORT_SUPPLEMENT` | `true` | 模擬日報與任務寫入 SQL |
| `APP_ONBOARDING_INGESTION_ENABLED` | `true` | 公司政策與新人 SOP 寫入 Qdrant |

第一次完整建立本機展示資料時，請保留預設值。設定 `APP_INGESTION_ENABLED=false` 只會停止權威文件與模擬日報的 Qdrant 匯入；SQL 模擬日報匯入、公司政策及新人 SOP 仍由各自開關控制。請勿把這個變數描述成「停用所有資料匯入」。

目前 `simulated_company_reports.json` 有 **162 份日報、329 筆任務、5 位作者**，日期範圍為 **2026-11-03 至 2026-12-09**。首次完整啟動時，日報 Qdrant 載入器預設匯入全部 162 份；SQL 載入器也以同一檔案載入 162 份結構化日報及其任務。實際載入仍以啟動日誌及當次設定為準。

聊天請求須附上已登入 Firebase 使用者的 ID Token；從驗證後的 JWT `sub` 取得使用者 UID，請勿在本文提供 UID 或 email。要延續同一段對話，請在每次請求沿用同一個 UUID `conversationId`。React UI 會自動產生並傳送；若省略，後端只建立單次請求的記憶 ID。`filters` 為選填；一般問答不需要傳入，省略時會依問題意圖檢索相應資料。可用以下命令獨立驗證後端 API：
```bash
export FIREBASE_ID_TOKEN="由已登入的 Firebase 使用者取得的 ID Token"
curl -X POST http://localhost:8080/api/v1/chat/query \
  -H 'Origin: http://localhost:5173' \
  -H 'Content-Type: application/json' \
  -H "Authorization: Bearer ${FIREBASE_ID_TOKEN}" \
  -d '{"message":"測試機的 IP 是多少？","conversationId":"8df87c7e-41f0-4b6f-8ddd-b3447b58842c"}'
```

成功時會取得包含 `answer`、`intent`、`intents` 與 `references` 欄位的 JSON 回應。`references` 會列出檢索來源的標籤、文件識別資訊，以及可用的來源 URL。`http://localhost:8080/` 並非前端頁面或聊天端點；請從 Vite 網址開啟 UI，並以 `POST /api/v1/chat/query` 呼叫聊天 API。

聊天 API 回應包含 `status`。`SUCCESS` 表示正常處理，`GUARDRAIL_BLOCKED` 表示輸入遭安全防護攔截，`RBAC_DENIED` 表示權限不足，`VALIDATION_ERROR` 表示請求內容無效，`ERROR` 表示服務處理失敗。前端不應將缺少或未知的狀態視為成功。

常見連線問題：
- 瀏覽器無法開啟前端：確認 `npm run dev` 正在執行，使用終端機顯示的網址，並確認 VS Code 已轉發 5173 埠。
- CORS 錯誤：確認前端頁面的來源與 `@CrossOrigin` 設定一致；若使用不同來源（含協定、網域或埠），需更新允許來源。
- API 回應服務錯誤：確認 Spring Boot 正在 8080 埠執行、Qdrant 正在 6334 埠執行，且已設定有效的 Gemini API Key（步驟 2 的 `SPRING_AI_GOOGLE_GENAI_API_KEY` 與 `APP_EMBEDDING_API_KEY`；若使用自己建立的 `application.properties`，也可用 `GOOGLE_API_KEY`）。

步驟 4：執行 Ground Truth 基準測試 (Benchmark Test)
開啟第二個 PowerShell 視窗，執行自動化評測腳本：
【單題驗證 (TC-001)】
```powershell
& "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -ExecutionPolicy Bypass -File ".\scripts\evaluate-ground-truth.ps1" -TestIds TC-001
```

【完整 Ground Truth 測試集】
```powershell
& "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -ExecutionPolicy Bypass -File ".\scripts\evaluate-ground-truth.ps1"
```

評測結果將自動儲存於 target/ground-truth-results-*.json。

步驟 5：執行意圖分類準確率測試
確認後端服務已啟動後，在 PowerShell 執行：
```powershell
& "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -ExecutionPolicy Bypass -File ".\scripts\evaluate-intent-accuracy.ps1"
```

測試集位於 `src/main/resources/Data/intent_testset.json`，包含 `ENVIRONMENT_DOC`、`DAILY_STATUS`、`GITHUB_SDLC` 與 `GENERAL_CHAT` 類別，並支援單標籤與多標籤案例。`DAILY_STATUS` 僅適用於查詢已記錄的歷史日報；一般工作建議屬於 `GENERAL_CHAT`。結果與整體準確率會儲存於 `target/intent-accuracy-*.json`。聊天 API 以 `intent` 回傳主要分類，並以 `intents` 回傳完整標籤。
評測腳本可用 `-TestIds INT-001,INT-007` 挑選題目、用 `-ModelLabel gemini-3.1-flash-lite` 註記模型；預設每題間隔 20 秒以降低 RPM 壓力。切換模型時須先以新的 `GEMINI_CHAT_MODEL` 值重啟後端。

## GitHub MCP 設定

- Node.js 與可執行的 `npx` 必須安裝在啟動 Spring Boot 的環境中。預設以 `npx -y @modelcontextprotocol/server-github` 啟動 MCP Server。
- `SdLcActionTools` 支援以 `GITHUB_TOKEN` 和 `GITHUB_REPO`（`owner/repository`）建立交接 Issue；也可使用 `GITHUB_PERSONAL_ACCESS_TOKEN`、`GITHUB_REPOSITORY_OWNER` 及 `GITHUB_REPOSITORY_NAME` 舊設定。PAT 建立 Issue 需具備目標 repository 的 Issues 寫入權限。
- `application.yml` 會將 `GITHUB_TOKEN` 映射至 `app.github.token`，將 `GITHUB_REPO` 映射至 `app.github.repo`。若 GitHub 回覆 HTTP 401，表示 API 未接受執行中後端實際送出的 token；請確認 token 值已在啟動後端的同一個 shell 設定且未被撤銷，然後重新啟動。Issue 寫入權限不足通常會回覆 HTTP 403，而非 401。
- 若要啟用 GitHub MCP 事件同步，仍需設定 `GITHUB_REPOSITORY_OWNER` 及 `GITHUB_REPOSITORY_NAME`。請勿將 token 寫入程式碼或提交至版本控制。
- `GITHUB_MCP_COMMAND` 與 `GITHUB_MCP_PACKAGE` 可分別覆寫啟動命令及 MCP 套件名稱。
- 啟用自動同步：設定 `GITHUB_SYNC_ENABLED=true`。預設在啟動 15 秒後首次同步，之後每 15 分鐘同步一次；可用 `GITHUB_SYNC_INTERVAL_MS`（毫秒）調整頻率。同步需要 MCP 提供 `list_commits`、`list_pull_requests`、`list_issues` 與 PR 留言工具。若 MCP 沒有 Issue 留言工具，系統會以同一個 PAT 呼叫 GitHub REST API 讀取 Issue 留言；API 失敗會讓該輪同步失敗並記錄錯誤，不會靜默略過。
- Commit、PR、Issue 及留言會以 repository 與 GitHub 原始 ID 產生穩定文件 ID；重複排程會更新同一筆 Qdrant point，而不新增重複文件。同步成功日誌會分別列出 Commit、PR、PR 留言、Issue、Issue 留言及總筆數，方便確認各類事件是否實際同步；失敗會記錄錯誤並在下個排程重試。
- `GITHUB_SYNC_PAGE_SIZE` 可設定每種清單的每頁筆數，範圍為 1–100，預設 100。每次處理各清單的第一頁，PR/Issue 清單依最近更新排序；留言則依 MCP 工具回傳的頁面處理。
- `QDRANT_GITHUB_EVENTS_COLLECTION` 可變更 GitHub 事件 collection 名稱，預設 `github_sdlc_events`。
- 每筆事件帶有可篩選的 `event_type`、`event_date`、`repository`、`author`、`state`、`labels`、`number` 元數據。`references` 保存關聯類型、目標類型/ID 與 URL；另提供 `reference_types`、`reference_ids`、`reference_urls` 扁平欄位供 Qdrant payload 過濾。PR 會連結 head commit，使用 `Closes/Fixes/Resolves #N` 的 PR 描述會建立 issue-pr 關聯；留言連回所屬 PR/Issue，文字中的 `#N` 會保留 mention 關聯。來源 URL 與 references 也附加在文件文字中，讓聊天回答能提供可點擊的 GitHub 連結。
- 聊天 API 可透過選填 `filters` 對 GitHub 語意檢索套用 payload filter（欄位可選 `eventType`、`repository`、`author`、`state`、`label`、`number`、`referenceType`、`referenceId`）。提供 `filters` 時只查詢 GitHub 事件，不會用日報或知識文件補答案；若沒有符合條件的事件，會直接回覆查無符合條件的 GitHub 事件。不提供 filters 時維持原有三庫檢索。例如：
  ```bash
  curl -X POST http://localhost:8080/api/v1/chat/query \
    -H 'Content-Type: application/json' \
    -H "Authorization: Bearer $ACCESS_TOKEN" \
    -d '{"message":"哪個 PR 修復登入問題？","role":"DEVELOPER","filters":{"eventType":"pull_request","state":"merged","label":"bug"}}'
  ```
- `GITHUB_SYNC_ENABLED` 預設為 `false`，因此原有聊天與啟動流程不會在未設定 GitHub PAT 時嘗試同步。要查詢最新同步資料，先啟用同步並等待成功日誌。
- `GITHUB_SDLC` 問題會同時檢索權威知識文件、日報與 GitHub 事件；對目前環境配置與 SOP 有衝突時，權威知識文件優先。提交、PR、Issue 與討論事實則以 GitHub 事件為依據。

Linux/macOS 啟動範例：
```bash
export GOOGLE_API_KEY="你的_GEMINI_API_KEY"
export GITHUB_PERSONAL_ACCESS_TOKEN="你的_GITHUB_PAT"
export GITHUB_REPOSITORY_OWNER="你的_GITHUB_組織或帳號"
export GITHUB_REPOSITORY_NAME="你的_REPOSITORY"
export GITHUB_SYNC_ENABLED=true
./mvnw spring-boot:run
```

PowerShell 請以 `$env:GITHUB_SYNC_ENABLED="true"` 啟用排程，並在啟動 `.\mvnw.cmd spring-boot:run` 前設定好上述必要環境變數。

## 文件與日報檢索優先級

- **使用者識別與對話記憶**：聊天 API 只接受通過 Firebase JWT 驗證的請求；`ChatController` 從已驗證的 `Jwt` principal 讀取 `sub`（Firebase UID），不信任請求本文提供的 UID、email 或 `role`。React 每個登入者的分頁建立 UUID `conversationId`，後端以 `<Firebase UID>:<conversationId>` 作為記憶 key，隔離不同使用者與不同對話。後續訊息必須沿用同一個 `conversationId`；省略時只會建立單次請求的記憶 ID，不會延續上下文。
- **記憶生命週期**：使用 `MessageWindowChatMemory` 保留最近 10 則訊息，儲存在應用程式記憶體，不需額外資料庫。重啟後記憶清空；目前不會跨分頁或瀏覽器重新整理保存 `conversationId`。
- 權威專案文件由 `src/main/resources/Data/knowledge_docs.json` 載入 `department_knowledge_docs_gemini_embedding_001` collection。
- 日報向量與結構化任務統計共用 `src/main/resources/Data/simulated_company_reports.json`；向量寫入目前設定的日報 collection（預設 `department_daily_reports_gemini_embedding_001`），SQL 由 `SupplementReportLoader` 載入。同一筆資料的 `author_uid`、作者、日期、`project_id`、`role_access` 及任務會保持一致。舊版 `mock_daily_reports.json` 不再作為此資料集的向量來源；舊 mock SQL 匯入預設停用，`LegacyMockRetirer` 會在啟動時清除舊展示資料。
- 單一 `ENVIRONMENT_DOC` 問題只檢索權威文件；單一 `DAILY_STATUS` 問題只檢索日報；同時涉及兩者時會同時檢索；`GENERAL_CHAT` 不執行向量檢索。
- 聊天 API 使用 OAuth 2.0 Bearer JWT。部署時必須設定 `JWT_ISSUER_URI` 為身分提供者的 OIDC issuer URL，並將 `FIREBASE_PROJECT_ID` 設為 Firebase 專案 ID；後端驗證 issuer、簽章、有效時間及 `aud` 專案對象。Firebase 專案 ID 預設為本專案的 `sdlc-ai-chatbot-e017d`，Firebase 公鑰來源預設為官方 JWKS URL，也可用 `FIREBASE_JWK_SET_URI` 覆寫；直接設定 JWKS 可避免啟動時依賴 OIDC issuer discovery。JWT 只從 `roles` 字串陣列讀取 `DEVELOPER`/`MANAGER` 權限；`roles` 缺失或空值時僅採用最低權限 `DEVELOPER`，未知角色不會升級權限。請求 JSON 中的 `role` 欄位不作為授權依據。`APP_CORS_ALLOWED_ORIGIN` 可設定前端來源，預設為 `http://localhost:5173`。
- API 呼叫需附上由該 issuer 簽發的 Firebase ID Token。React 開發 UI 已整合 Firebase Email/Password 登入，登入後會自動取得並以 Bearer token 傳送 ID Token；前端角色選擇僅顯示 token 中已授權的 `roles`，不會把角色當成授權依據傳給後端。請先依 `my-ai-ui/README.md` 設定 Firebase Web App 環境變數，並在 Firebase Authentication 建立帳號及由可信任管理端設定角色 claim。不要把服務帳戶憑證放入 Vite 環境變數。
- 日報檢索會在 Qdrant 端套用 `role_access` filter：`DEVELOPER` 可查 `DEVELOPER`/`PUBLIC`，`MANAGER` 可查 `MANAGER`/`DEVELOPER`/`PUBLIC`。所有目前的 mock 工程日報明確標為 `DEVELOPER`；新增主管專屬報告時必須在來源資料標 `MANAGER`。舊 Qdrant 日報沒有 `role_access` 時不會符合任何角色 filter；請在部署時啟用一次 `APP_INGESTION_ENABLED=true` 重新匯入，確認標籤寫入後再關閉啟動匯入。
- Prompt injection 命中時，請求會在意圖分類、Qdrant 與 Gemini 呼叫之前被攔截。無符合權限的日報檢索結果會直接回覆「在您的權限範圍內未找到相關紀錄。」。
- Firebase 角色包含 `DEVELOPER`（員工）、`MANAGER`（部門主管）與 `ADMIN`（後台管理者）。`MANAGER` 可查全團隊最新工作進度，系統會依作者從 SQL 取最新一份日報並分組彙整任務進度與完成度。`ADMIN` 依職責分離只能使用 `/api/v1/admin/**`，不可使用聊天、RAG、日報及其他一般業務 API（一律 403）；`/api/v1/admin/**` 提供後台使用者管理（建立帳號、變更角色，Step 5f），管理員不會建立日報作者映射。後台預設關閉：一般環境需設定 `APP_ADMIN_ENABLED=true`，並在後端所在電腦執行 `gcloud auth application-default login`（需 Firebase Authentication Admin 權限）。`local` profile 預設啟用後台並於啟動時將 `dev5_test@example.com` 的 Firebase `roles` claim 同步為 `DEVELOPER`；可用 `APP_ADMIN_ENABLED=false` 關閉。Audit Logs 查詢與 Qdrant 管理等後台功能尚未實作。
- 舊 `mock_daily_reports.json` 中的主管示範日報不再載入；目前 `simulated_company_reports.json` 為開發者報告資料集。舊資料庫與向量庫中的 mock 副本會在啟動時由 `LegacyMockRetirer` 清除 (`app.data.retire-legacy-mock=false` 可關閉)。
- 展示用的「AI 模擬公司日報」(`simulated_company_reports.json`) 目前包含 162 份日報、329 筆任務、5 位作者，日期範圍為 2026-11-03 至 2026-12-09；專案名稱標示「（AI 模擬資料）」。同一份資料由 `VectorIngestionService` 載入日報 Qdrant collection，並由 `SupplementReportLoader` 載入 SQL；`app.sql.import-supplement=false` 可停用 SQL 載入。這些是模擬／開發資料，不是真實企業紀錄。UID、作者、專案與模組分別以 `user_authors.json`、`mentors.json`、`mentor_modules.json`、`onboarding_profiles.json` 為團隊主檔；`TeamRosterConsistencyTests` 驗證名冊及日報間的關聯。
- 日報可能記錄測試機 IP `192.168.1.100`，權威文件記載的現行 IP 為 `192.168.1.105`。若問題涉及現行環境配置，系統以權威文件為準；日報僅代表歷史工作紀錄。Ground Truth 的 TC-003 用來檢查回答是否採用權威文件。
- 可用 `QDRANT_KNOWLEDGE_DOCS_COLLECTION` 與 `QDRANT_DAILY_REPORTS_COLLECTION` 分別設定 collection 名稱。日報 collection 預設沿用既有 `QDRANT_COLLECTION` 設定。

---

📊 評測結果 (Evaluation Results)

每一列都是「一次評測」：模型、日期與結果檔各自獨立，**不同列的數字不可合併或互相比較**（模型、資料版本與程式版本都不同）。結果檔在 `docs/progress/eval/`，由 `demo/scripts/eval/evaluate.mjs` 產生。 檢索品質（來源編號比對的精確率與召回率）可用 `demo/scripts/eval/retrieval-quality.mjs` 離線計算，說明與限制見 `docs/progress/step8-retrieval-quality.md`。 混合檢索（向量＋關鍵字，預設關閉、尚未實測）見 `docs/progress/step11-hybrid-retrieval.md`。

系統監控（主管專用面板與 `GET /api/v1/monitoring/summary`，統計只存在記憶體）見 `docs/progress/step9-monitoring.md`。

待辦中心（主管與員工各自的待辦清單，`GET /api/v1/inbox`）見 `docs/progress/step10-inbox.md`。

目前測試集：Ground Truth 28 題、意圖分類 28 題。每次評測只納入當時支援且未標為略過的題目，所以題數會少於 28。

| 日期 | 模型 | 範圍 | 標準答案：引用全部預期來源 | 意圖辨識準確率 | 回應時間 P50／P95 | 結果檔 |
|---|---|---|---|---|---|---|
| 2026-12-04 | Gemini（依當時執行者本機設定，確切模型無法確認） | 日報、環境文件、一般對話、GitHub、停滯、安全攔截類別，每題 3 次，96 個請求（成功 95，INT-004 為 HTTP 500） | 83.3%（18 題 54 次） | 100%（14 題 41 次） | 12.09 秒／29.28 秒 | `eval-20261204-145002` |
| 2026-12-09 | ollama qwen2.5:7b ＋ bge-m3 | 只跑意圖分類題（不含標準答案題），每題 3 次，38 個請求（成功 37，INT-020 無回應） | 未評測 | 91.9%（13 題 37 次；INT-026 三次都誤判為趨勢分析） | 0.02 秒／57.73 秒（新人導引 P50 65.35 秒） | `eval-20261209-065318` |
| 2026-12-13 | ollama qwen2.5:7b ＋ bge-m3（CPU） | 只跑新人導引與環境文件 6 題，每題 2 次，12 個請求（全部成功） | 75.0%（4 題 8 次；TC-021 0/2） | 100%（2 題 4 次） | 57.33 秒／103.26 秒 | `eval-20261213-163519` |
| 2026-12-14 | gemini-3.5-flash-lite | 標準答案 26 題（略過 TC-005、TC-013）＋意圖分類 28 題，每題 2 次，108 個請求（成功 106，2 次 HTTP 500，已於 PR #50 修正） | 26.9%（題庫過期與計分錯誤，見下方說明，不可引用） | 96.3%（只有 INT-025 分錯，已於 PR #50 修正） | 1.18 秒／2.93 秒 | `eval-20261214-113309` |
| 2026-12-15 | gemini-3.5-flash-lite | 標準答案 26 題（略過 TC-005、TC-013；題庫已依 11/03–12/09 資料重寫）＋意圖分類 28 題，每題 2 次，108 個請求（全部成功） | 84.6%（26 題 52 次；未通過 TC-002、TC-006、TC-009、TC-014，見下方說明） | 100%（28 題 56 次） | 2.55 秒／9.89 秒 | `eval-20261215-093320` |
| 2026-12-15（修正路由後） | gemini-3.5-flash-lite | 同上：標準答案 26 題＋意圖分類 28 題，每題 2 次，108 個請求（全部成功） | 96.2%（26 題 52 次；只有 TC-009 未通過） | 100%（28 題 56 次） | 2.38 秒／12.55 秒 | `eval-20261215-103839` |
| 2026-12-15（Ollama 完整） | ollama qwen2.5:7b ＋ bge-m3（CPU） | 標準答案 26 題（略過 TC-005、TC-013）＋意圖分類 28 題，**每題 1 次**，54 個請求（全部成功） | 65.4%（26 題 26 次；未通過 TC-001、002、007、008、015、016、019、025、026） | 96.4%（28 題；INT-015 少判環境文件） | 40.65 秒／82.19 秒 | `eval-20261215-123246` |
| 2026-12-15（Ollama 日期篩選驗證） | ollama qwen2.5:7b ＋ bge-m3（CPU） | 只跑原本未通過的 9 題（TC-001、002、007、008、015、016、019、025、026），**每題 3 次**，27 個請求（全部成功），**僅局部驗證、不是完整評測** | 來源命中 9/9 題（27 次全中）；人工核對內容：7 題正確、TC-001 大致正確（多一句矛盾的「未找到」）、TC-002 答錯（回「未找到」） | 未跑 | 56.28 秒／77.16 秒（全為日報題，不可與完整評測直接比較） | `eval-20261215-135409` |
| 2026-12-16（日期篩選與路由修正後） | gemini-3.5-flash-lite | 標準答案 26 題（略過 TC-005、TC-013）＋意圖分類 28 題，每題 2 次，108 個請求（全部成功） | 100%（26 題 52 次全部引用到預期來源；TC-009、TC-022、TC-026 已修正） | 96.4%（28 題 56 次；INT-015 同時問 SOP 與日報時只判成日報，已於 PR #68 修正，見下一列） | 2.33 秒／10.57 秒 | `eval-20261216-124830` |
| 2026-12-16 晚（INT-015 修正後重跑） | gemini-3.5-flash-lite | 同上，108 個請求（全部成功） | 100%（26 題 52 次） | 100%（28 題 56 次；INT-015 已判成環境文件＋日報） | 2.14 秒／12.57 秒 | `eval-20261216-140030` |
| 2026-12-16 晚（混合檢索困難題，關閉） | gemini-3.5-flash-lite | 困難題 10 題 ×1 輪（僅日報檢索題，非完整評測） | 9／10（90%） | — | 14.6 秒／27.4 秒 | `eval-20261216-154417` |
| 2026-12-16 晚（混合檢索困難題，開啟） | gemini-3.5-flash-lite | 同上，開啟 `app.retrieval.hybrid.enabled` | 9／10（90%，與關閉相同） | — | 13.8 秒／65.5 秒 | `eval-20261216-155211` |
| 2026-12-17 凌晨（Ollama 完整重跑，日期篩選與路由修正後） | ollama qwen2.5:7b ＋ bge-m3（CPU） | 標準答案 26 題（略過 TC-005、TC-013）＋意圖分類 28 題，**每題 1 次**，54 個請求（全部成功） | 100%（26 題 26 次；只比對來源，人工核對有 2 題內容答錯：TC-002、TC-018） | 100%（28 題） | 30.45 秒／80.96 秒 | `eval-20261216-165944` |
| 2026-12-19（獨立測試集 holdout） | gemini（標記 gemini-holdout） | 獨立出題 39 題（含 8 題查無資料題），每題 1 次，39 個請求（全部成功），程式凍結後只跑一次 | 69.2%（27／39 引用到全部預期來源；人工核對內容完全正確 29 題，見 `docs/progress/holdout-results.md`） | 未跑 | 1.64 秒／2.21 秒 | `eval-20261219-054506` |

說明：
- 12/4 的 Gemini 評測發生在資料換成 11/03–12/09 模擬資料之前，之後程式也有變動（重排模式、廣泛涵蓋、日期篩選、權威文件角色過濾），這些數字不代表目前版本。
- 12/14 的標準答案命中率只有 26.9%（26 題中有 19 題未通過），**不代表系統變差**，原因是題庫與評測腳本有問題：15 題問的是 10 月日報，但目前資料是 11/03–12/09，本來就查不到；3 題防幻覺題（TC-026～028）系統答對了「查無資料」，但腳本把「沒有來源」算成失敗；1 題 IT 工單題（TC-022）的回答本來就不引用來源。題庫已於 12/15 依現在的資料重寫、腳本計分也已修正，12/15 已用重寫後的題庫重跑，結果見 12/15 那一列。
- 12/14 評測時，主管查不到日報也會被標成 `RBAC_DENIED`，因此 16 次「權限拒絕」不全是真的被權限擋下。之後主管查無日報改回傳 `NO_DATA`（員工維持模糊說法與 `RBAC_DENIED`），新的評測會分開統計。
- 12/13 的 TC-021 失敗是問句路由誤判，已修正（PR #44），修正後的 12/14 評測 TC-021 已答對。
- 12/15 的標準答案命中率 84.6%，未通過的 4 題都是問句被分到別的功能（路由問題），不是檢索失敗：TC-002、TC-006、TC-014 問「某人某天卡在哪裡」，被當成停滯偵測（TC-002、TC-014 的內容其實有講到卡關原因，但沒有引用日報；TC-006 回「沒有發現停滯」，與資料不符，因為林小華 11/20 確實有一項卡關任務）；TC-009 的「驗證新進帳號 Firebase 權限」被當成新人導引，回查無紀錄。修正意圖分類提示後重跑（下一列），TC-002、TC-006、TC-014 已改走日報查詢並引用到正確日報；TC-009 仍被分到新人導引，尚未修正。
- 12/15 當天較早的一次評測（命中率 46.2%）作廢，未保留結果檔：當時 Qdrant 的日報 collection 是空的（啟動時 Gemini Embedding 被限流，日報沒寫入），所以日報題全部查無資料。已改為小批寫入並在被限流時重試。
- 12/15 修正路由後，標準答案命中率 96.2%（25/26 題）。P95 回應時間從 9.89 秒變成 12.55 秒，差異主要在 Gemini 回應的波動（一般對話 P95 13.83 秒，與這次修改無關），兩次都沒有開啟 Gemini 呼叫次數的量測，不能據此判斷變慢；每次評測只有 2 次重複，不要把這兩個數字互相比較。
- 12/15 修正路由後仍有的限制：INT-007「本週團隊日報」會混進其他週的日報（「本週」尚未處理）；TC-026 查無日期時，LLM 仍會用「在您的權限範圍內未找到相關紀錄」的說法（目前只有完全沒撈到日報時才回「查無」）。
- 意圖辨識準確率只檢查分類，不檢查回答內容。12/15 的意圖題 INT-004「陳大明昨天完成了哪些工作？」今天是 12/15、昨天沒有日報，系統卻回答 12/03、12/04 的內容（兩次還不一樣），這類「相對日期」問題的回答目前沒有被評測抓到。
- 12/15 Ollama 完整評測只跑 1 次、程式版本與 Gemini 那列不同（Ollama 應已包含 PR #57 的路由規則），**不可與 Gemini 列直接比較**。9 題未通過中，2 題內容正確但來源沒列對（TC-002、TC-008），7 題內容錯誤或誤導（含 TC-026 用其他日期代替）；共同現象是回傳同一人、不同日期的日報。逐題核對與建議見 `docs/progress/step7-gemini-vs-ollama.md`。
- 12/15 夜間「日期篩選驗證」列：PR #64（指名同仁＋明確日期改用作者與日期精確篩選）後，只重跑原本失敗的 9 題。來源全中，但自動評測只看來源，答案內容是人工逐題對照標準答案；TC-002 檢索正確、模型卻回「未找到」，屬 qwen2.5:7b 理解問題。Gemini（12/16）與 Ollama（12/17）的完整評測都已在修正後重跑，見上表。
- 12/17 凌晨 Ollama 完整重跑（檔名時間為 UTC）：命中率 65.4% → 100%、意圖 96.4% → 100%，主要是日期精確篩選與路由修正的效果，不是模型變好；每題只跑 1 次，程式版本與 Gemini 那列也不完全相同。答案內容人工核對：TC-002、TC-018 答錯（資料存在卻回「未找到」），TC-001、006、009、014、017 結尾多一句矛盾的「未找到」，詳見 `docs/progress/step7-gemini-vs-ollama.md`。
- Ollama 的回應時間偏長是 CPU 執行 7B 模型所致，詳見 `docs/progress/step6-ollama-latency.md`。
- 「引用預期來源」只檢查回答是否引用標準答案指定的文件或日報編號，不評斷答案內容是否正確，內容仍需人工審閱。
- 專項實驗（回答被截斷、重排模式、廣泛涵蓋、停滯期間）見 `docs/progress/step5h-*.md`。

---
## 結構化統計資料庫 (SQL) 與交接摘要

日報的「語意內容」仍存放於 Qdrant；可做統計的欄位（進度 %、優先度、是否卡關）另存於 SQL，數字由 SQL / 程式計算，不經過 LLM。

- **資料庫**：預設為本機 H2 檔案 `demo/data/daily_reports`（已加入 `.gitignore`）。可用 `APP_DB_URL`、`APP_DB_USER`、`APP_DB_PASSWORD` 改成其他資料庫（例如 MySQL）。
- **資料表**：`daily_reports`、`report_tasks`、`user_authors`（見 `src/main/resources/schema.sql`）。
- **範例資料**：`SupplementReportLoader` 由 `Data/simulated_company_reports.json` 同步載入日報與預先結構化任務至 SQL；舊 `Data/mock_daily_tasks.json` 的 `MockTaskSqlLoader` 預設停用，舊資料由啟動清理器退場。
- **新增日報**：聊天視窗輸入「新增日報：…」時，除寫入 Qdrant，也會用 Gemini 抽取任務寫入 SQL；抽取失敗只記警告，不影響日報本身。
- **登入帳號與作者**：`Data/user_authors.json` 維護 Firebase UID、email、角色、作者、負責專案及技術模組；JWT `sub` 必須對上 UID，新增日報時以已驗證登入者為作者，UID 也會寫入 SQL 與 Qdrant metadata。員工只能查自己的交接摘要，主管可查任何人。`ADMIN` 沒有日報作者映射，且不能呼叫聊天／日報 API。
- **交接摘要 API**：`GET /api/v1/handover/summary?author=&from=yyyy-MM-dd&to=yyyy-MM-dd&sort=priority|progress&projectId=`（需 Bearer Token）。主管／本人查詢未指定日期時，預設取該作者最新日報往前 14 天；員工查詢他人且有代理授權時，未指定日期則從所選授權的 `start_date` 查到今天，SQL 仍會依每筆授權的專案與有效日期再次限縮。專案 ID 支援多段連字號（例如 `PRJ-SDLC-CORE`）。任務會去重、分類（DONE / IN_PROGRESS / BLOCKED / NOT_STARTED）並依優先度或進度排序。
- **聊天視窗整合**：問「幫我整理我的交接」、「整理林小華的交接」會被判成 `HANDOVER_SUMMARY` 意圖（固定句型由 `HandoverIntentRules` 先判斷，其餘交給 Gemini 分類），直接用 SQL 結果排版回覆，Gemini 只補「交接建議」，不經手數字。員工問別人會回 `RBAC_DENIED`。
- **員工日報檢索只能看自己**：員工（DEVELOPER）在聊天視窗查日報時，Qdrant 篩選會加上 `author = 自己`（作者由登入帳號對應）；沒有對應作者的員工查不到任何日報。主管不受限制。
- **新人導引與公司政策 (Step 3a)**：`Data/company_policy.json`、`Data/onboarding_sop.json` 啟動時寫入 Qdrant 的 `company_policy`、`onboarding_sop` collection（可用 `app.qdrant.company-policy-collection`、`app.qdrant.onboarding-sop-collection` 改名）。問「日報怎麼寫」、「環境怎麼建置」、「特休規定」等會判成 `ONBOARDING_GUIDE`，只檢索這兩個 collection。政策類文件為模擬資料，請換成實際制度。
- **新增測試帳號**：Firebase 建立帳號後，用 `scripts/firebase-admin`（`npm run set-role`）設定角色，再將 UID、email、角色、作者、專案及模組一併加入 `Data/user_authors.json` 與適用的 mentor／新人資料，重啟後端即可。Firebase 帳號與 custom claims 必須另行建立；本機 JSON 不會修改 Firebase。

> 資料表若新增欄位，既有的本機 H2 檔案不會自動更新，請刪除 `demo/data/` 後重新啟動（範例資料會自動重新匯入）。
