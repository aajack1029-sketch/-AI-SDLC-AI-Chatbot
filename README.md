# SDLC AI Chatbot

本專題是一套以大型語言模型為核心的智慧工作協作平台，整合工作日報、知識文件、GitHub SDLC 事件、任務統計、新人導引與受控的跨系統操作。系統以 React 前端、Spring Boot 後端、Qdrant 向量資料庫及 H2 SQL 資料庫組成；聊天模型可使用 Google GenAI，另提供 Ollama `local` profile。

> 本專案內的 `simulated_company_reports.json`、公司政策及新人 SOP 是專題展示／開發用模擬資料，不是真實企業營運紀錄。請勿將其描述為真實公司資料。

## 目前專案版本

以下版本依本專案 `demo/pom.xml`、`demo/.mvn/wrapper/maven-wrapper.properties`、`my-ai-ui/package.json` 與 `my-ai-ui/package-lock.json` 核對。`package.json` 是版本範圍，括號內為 lockfile 實際解析版本。

| 元件 | 專案設定／版本 |
|---|---|
| Java | 17 |
| Spring Boot | 4.1.1 |
| Spring AI | 2.0.1 |
| Maven Wrapper | 3.9.16（由 wrapper 自動下載／使用） |
| React / React DOM | `^19.2.8` |
| TypeScript | `~6.0.2`（lockfile：6.0.3） |
| Vite | `^8.3.0`（lockfile：8.3.4） |
| `@vitejs/plugin-react` | lockfile：6.1.2 |
| 向量資料庫 | Qdrant，開發啟動範例使用 `qdrant/qdrant:v1.18.0` |
| 結構化資料庫 | H2（本機檔案模式，預設） |
| AI 模型整合 | Spring AI Google GenAI Starter、Ollama Starter |

**Node.js 版本需求：** Vite 8.3.4 與 `@vitejs/plugin-react` 6.1.2 的 lockfile 套件宣告 Node.js `^20.19.0 || >=22.12.0`。請使用 Node.js 20.19.0 以上的 20.x，或 22.12.0 以上版本。

## 專案結構

- `my-ai-ui/`：React、TypeScript、Vite 前端。
- `demo/`：Spring Boot 後端、聊天 API、RAG 與 SQL 功能。
- `demo/src/main/resources/Data/`：知識文件、模擬日報、新人導引及評測資料。
- `demo/scripts/`：Ground Truth 與意圖分類評測腳本。
- `docs/architecture.md`：系統架構圖、資料庫關聯圖（ERD）、聊天請求流程圖，以及 IT 工單與交接流程圖（圖片在 `docs/img/`）。
- `docs/`：開發進度、評測及部署文件。
- [後端詳細文件](./demo/README.md)
- [前端 Firebase 設定說明](./my-ai-ui/README.md)

## 環境需求

- Java 17。
- Docker Desktop／Docker Engine（執行 Qdrant）。
- Node.js 20.19.0 以上（20.x），或 22.12.0 以上，以及 npm。
- Google GenAI API Key（使用 Google GenAI 模式時）。
- Firebase 專案及已設定角色的 Firebase Authentication 使用者，供需要登入的 API 使用。
- GitHub Personal Access Token 僅在使用 GitHub MCP／Issue 功能時需要。

後端使用專案內的 Maven Wrapper，不必先安裝全域 Maven。Windows 使用 `mvnw.cmd`；Linux／macOS 使用 `./mvnw`。

## 啟動方式

前端、後端及 Qdrant 是分開執行的服務。以下命令以 Windows PowerShell 為例；請在三個終端機視窗分別執行。

### 1. 啟動 Qdrant

第一次建立容器：

```powershell
docker run -d --name qdrant-dev -p 6333:6333 -p 6334:6334 qdrant/qdrant:v1.18.0
```

若容器已存在但停止，使用：

```powershell
docker start qdrant-dev
```

Qdrant HTTP 管理介面預設為 `http://localhost:6333`，後端使用 gRPC `localhost:6334`。

### 2. 設定並啟動後端（Google GenAI）

在第一個 PowerShell 視窗，從專案根目錄進入 `demo`。請將 Firebase 專案 ID 及 API Key 換成自己的值，不要把真實金鑰提交到 Git：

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

上述環境變數名稱對應目前程式實際讀取的 Spring properties：Google GenAI Chat API Key、`app.embedding.api-key`、JWT issuer、JWT audience 及 Firebase JWK Set URI。一般本機啟動不需要啟用 `staging` profile；`application-staging.properties` 是雲端 Staging 設定，會另外要求 Qdrant Cloud 等環境變數。

後端預設監聽 `http://localhost:8080`。聊天及業務 API 需要 Firebase ID Token；前端登入後會自動附上 Bearer Token。Firebase Web App 的前端設定請依 [`my-ai-ui/README.md`](./my-ai-ui/README.md) 完成。

### 3. 啟動前端
**首次設定（僅第一次建立 `.env` 時執行，若已有 `.env` 請勿重複覆蓋）：**

在第二個 PowerShell 視窗，從專案根目錄執行：

```powershell
cd .\my-ai-ui
Copy-Item .env.example .env
notepad .env
npm ci
npm run dev
```

在 `.env` 填入 Firebase Web App 的公開用戶端設定（`VITE_FIREBASE_API_KEY`、`VITE_FIREBASE_AUTH_DOMAIN`、`VITE_FIREBASE_PROJECT_ID`、`VITE_FIREBASE_APP_ID`），並確認 API URL 指向本機後端。`VITE_*` 變數會進入瀏覽器 bundle；不可放入 Firebase Admin service account、Gemini API Key、GitHub Token 或其他伺服器祕密。

Vite 預設網址為 `http://localhost:5173`。前端和後端分開啟動；不要期待 `http://localhost:8080/` 顯示 React 頁面。
**第二次啟動前端：**
```powershell
cd .\my-ai-ui
npm run dev
```

### 4. 可選：使用 Ollama 本機模型

若要使用專案的 `local` profile，請先啟動 Ollama，並下載 `qwen2.5:7b` 與 `bge-m3`。這個 profile 會使用 Ollama 作為聊天與 Embedding 模型，不需要 Google GenAI API Key。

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


`application-local.properties` 預設使用 `qwen2.5:7b` 與 `bge-m3`，並使用與 Gemini embedding 不同的 Qdrant collection 名稱。此 profile 的管理功能設定也與一般 profile 不同；若不測試管理功能，可在啟動前設定 `$env:APP_ADMIN_ENABLED = "false"`。

## 啟動資料匯入行為

目前資料匯入由不同元件及開關管理，不能把 `APP_INGESTION_ENABLED=false` 解讀成「所有資料都不匯入」：

| 設定 | 預設值 | 控制範圍 |
|---|---:|---|
| `APP_INGESTION_ENABLED`（`app.ingestion.enabled`） | `true` | `knowledge_docs.json` 與 `simulated_company_reports.json` 寫入 Qdrant |
| `APP_INGESTION_LIMIT`（`app.ingestion.limit`） | `0` | Qdrant 日報匯入上限；`0` 代表全部匯入 |
| `APP_SQL_IMPORT_SUPPLEMENT`（`app.sql.import-supplement`） | `true` | 模擬日報與任務匯入 SQL |
| `APP_ONBOARDING_INGESTION_ENABLED`（`app.onboarding.ingestion.enabled`） | `true` | 公司政策及新人 SOP 寫入 Qdrant |

首次本機啟動如要建立完整展示資料，請保留上述預設值。若將 `APP_INGESTION_ENABLED=false`，只會停止權威文件及模擬日報的 Qdrant 匯入；SQL 模擬日報匯入及公司政策／新人 SOP 匯入仍由各自開關控制。

## 專案內資料筆數（依目前 JSON 檔案實際統計）

以下是 ZIP 中資料檔案的筆數，不代表真實企業資料，也不保證每次啟動都會全部寫入外部服務（仍受上述匯入開關影響）。

| 資料檔 | 實際筆數／內容 | 用途及備註 |
|---|---:|---|
| `simulated_company_reports.json` | 162 份日報 | 模擬資料：AI 產生的展示日報；5 位虛構作者，日期 2026-11-03 至 2026-12-09 |
| 同一檔案中的 `tasks` | 329 筆任務 | 模擬資料：每份日報內任務陣列加總；與日報共用資料來源 |
| `knowledge_docs.json` | 1 份文件 | 模擬資料：權威知識文件（測試機 IP 為內網示範位址）；含 `role_access` |
| `company_policy.json` | 4 份文件 | 模擬資料：虛構的公司政策 |
| `onboarding_sop.json` | 5 份文件 | 模擬資料：虛構的新人 SOP |
| `mentors.json` | 5 位 Mentor | 模擬資料：虛構人物，信箱為 example.com 測試信箱 |
| `mentor_modules.json` | 9 個模組 | 模擬資料：Mentor／技術模組對應 |
| `onboarding_profiles.json` | 1 份新人檔案 | 模擬資料：新人導引示範資料 |
| `onboarding_steps.json` | 10 個步驟 | 模擬資料：新人導引步驟定義 |
| `user_authors.json` | 7 筆對應資料 | 測試資料：Firebase 測試帳號與作者對應（非真實員工） |
| `handover_delegations.json` | 2 筆 | 測試資料：請假交接授權示範 |
| `ground_truth_testset.json` | 28 題 | 評測資料：Ground Truth |
| `intent_testset.json` | 28 題 | 評測資料：意圖分類 |

`mock_daily_reports.json` 與 `mock_daily_tasks.json` 各有 71 筆，是舊版／工具用途資料，不是目前一般啟動時使用的主要日報種子來源。`mock_daily_reports.json` 仍被一次性 `MockTaskExtractionRunner` 工具讀取；不要將它的筆數加到目前 162 份日報之上。

## 驗證與測試

前端（在 `my-ai-ui` 目錄）：

```powershell
npm ci
npm run build
npm run lint
npm test
```

前端測試使用 Vitest（`npm test`，12/15 加入）：目前有 40 個測試（8 個檔案），涵蓋甜甜圈圖、折線圖與數字格式、角色顯示文字、交接與收件匣資料處理，以及停滯提醒、收件匣、監控三個面板（例如員工看不到「立即檢查」、確認後狀態更新、403 顯示沒有權限）。主畫面 `App.tsx` 與其他面板尚未有元件測試。

後端（在 `demo` 目錄）：

```powershell
.\mvnw.cmd test
```

Ground Truth 與意圖分類評測腳本位於 `demo/scripts/`，需先啟動後端，並依腳本要求提供已登入使用者的 Firebase ID Token／可用測試帳號。請以當次產生於 `demo/target/` 的結果作為該次測試依據，不要將不同模型、不同資料版本或不同日期的評測數字合併成同一項準確率。

## GitHub MCP（選用）

GitHub MCP 事件同步不是啟動聊天系統的必要條件。需要使用時，才設定 GitHub Personal Access Token、repository owner/name，並明確啟用 `GITHUB_SYNC_ENABLED=true`。Token 只能放在後端環境變數或安全的祕密管理服務，不可放入前端 `.env` 或提交至版本控制。詳細設定與可用環境變數請參閱 [`demo/README.md`](./demo/README.md)。

## 相關文件

- [後端功能、RAG、資料匯入與 GitHub MCP 詳細說明](./demo/README.md)
- [前端 Firebase Authentication 設定](./my-ai-ui/README.md)
- [開發與評測紀錄](./docs/)
