# 系統架構、資料庫關聯與請求流程

簡報用的圖片在 `docs/img/`：`architecture-overview.png`、`architecture-erd.png`、`architecture-chat-flow.png`（由本文的 Mermaid 產生，修改圖時請同步更新）。

本文件的圖都以 Mermaid 撰寫，GitHub 會直接顯示成圖。內容依 `AppConfig.java`、`ChatAssistantService.java` 與 `schema.sql` 整理（2026-12-14）。專案內的資料皆為模擬資料。

## 1. 系統架構

```mermaid
flowchart LR
    User["使用者<br/>員工 / 主管 / 管理員"] --> UI["React 前端<br/>(my-ai-ui, Vite)"]
    UI -- "Firebase 登入取得 ID Token" --> FBA["Firebase Authentication"]
    UI -- "HTTPS + Bearer Token" --> API

    subgraph Backend["Spring Boot 後端 (demo)"]
        API["Security 層<br/>JWT 驗證與角色檢查"] --> Chat["ChatController<br/>ChatAssistantService"]
        API --> Admin["Admin API<br/>使用者與角色管理"]
        API --> Others["日報 / 交接 / 提醒 / 新人導引 / 操作紀錄 API"]
        Chat --> Rules["規則路由與安全檢查<br/>(攔截 prompt injection)"]
        Chat --> Handlers["受控操作<br/>需使用者確認 (HITL)"]
        Chat --> RAG["RAG 檢索<br/>依角色過濾"]
    end

    Admin --> FBA
    RAG --> VS[("Qdrant 向量資料庫<br/>6 個 collection")]
    Others --> SQL[("H2 / SQL<br/>12 張資料表")]
    Handlers --> SQL
    Chat --> LLM["語言模型<br/>Google Gemini 或 本機 Ollama<br/>(qwen2.5:7b + bge-m3)"]
    RAG --> LLM
    Handlers --> GH["GitHub<br/>(MCP / REST：Issue、事件)"]
    GH -- "事件同步" --> VS
```

重點：
- 角色只來自 Firebase ID Token 的 `roles`，由後端驗證；缺少角色時一律拒絕。
- 聊天與 RAG 只開放 `DEVELOPER`、`MANAGER`；`ADMIN` 只能管理使用者。
- 有副作用的操作（建立 IT 工單、分享操作紀錄、建立 GitHub Issue、核准到職日）都先產生草稿，使用者確認後才會執行。
- 統計數字（進度、停滯、趨勢）由 SQL 與程式計算，不經過語言模型。例外：在聊天中新增日報時，若日報沒有寫進度百分比，由語言模型估算後才寫入 SQL；預先匯入的模擬日報則是事先結構化的資料。

### Qdrant 的 6 個 collection

| collection（Bean 名稱） | 內容 | 角色過濾 |
|---|---|---|
| `knowledgeDocsVectorStore` | 權威知識文件（環境配置、部署 SOP） | `role_access`：員工看 PUBLIC／DEVELOPER，主管再加 MANAGER |
| `dailyReportsVectorStore` | 日報 | `role_access` ＋ 員工只能查自己 |
| `handoverTaskVectorStore` | 交接任務投影 | 限定被委託人本人、`role_access` 為 DEVELOPER／PUBLIC，且在已核准的委託範圍（專案、日期）內 |
| `githubEventsVectorStore` | GitHub commit／Issue／PR 事件 | 無（全員可看，同事可直接交接） |
| `companyPolicyVectorStore` | 公司政策 | 不過濾（內容皆為 PUBLIC，所有員工可看） |
| `onboardingSopVectorStore` | 新人導引 SOP | 不過濾（內容皆為 PUBLIC，所有員工可看） |

## 2. 資料庫關聯（ERD）

實線代表資料庫有外鍵；虛線代表程式依 email、作者姓名或 Firebase UID 對應，資料庫沒有外鍵。

```mermaid
erDiagram
    daily_reports ||--o{ report_tasks : "FK report_id"
    user_authors ||..o| onboarding_profiles : "email"
    onboarding_profiles ||..o{ onboarding_step_progress : "email"
    onboarding_profiles ||..o{ onboarding_start_proposals : "email"
    user_authors ||..o{ it_support_tickets : "requester_email"
    user_authors ||..o{ agent_action_logs : "actor_email"
    user_authors ||..o| agent_action_log_shares : "actor_email"
    user_authors ||..o{ handover_delegations : "delegate_uid = firebase_uid"
    daily_reports }o..o{ handover_delegations : "author + project"
    daily_reports }o..o{ analytics_alerts : "author"

    daily_reports {
        VARCHAR report_id PK
        DATE report_date
        VARCHAR author
        VARCHAR author_uid
        VARCHAR role_title
        VARCHAR project
        VARCHAR role_access
    }
    report_tasks {
        BIGINT id PK
        VARCHAR report_id FK
        VARCHAR task_name
        INT progress_percent
        VARCHAR priority
        BOOLEAN is_blocked
        VARCHAR blocker_note
    }
    user_authors {
        VARCHAR email PK
        VARCHAR author
        VARCHAR firebase_uid
    }
    onboarding_profiles {
        VARCHAR email PK
        DATE start_date
        VARCHAR mentor
        VARCHAR firebase_uid
        VARCHAR author
    }
    onboarding_step_progress {
        VARCHAR email PK
        INT step_id PK
        TIMESTAMP completed_at
    }
    onboarding_start_proposals {
        BIGINT id PK
        VARCHAR email
        DATE proposed_date
        VARCHAR status
        VARCHAR decided_by
        DATE final_date
    }
    it_support_tickets {
        BIGINT id PK
        VARCHAR requester_email
        VARCHAR category
        VARCHAR summary
        VARCHAR status
        VARCHAR github_issue_url
    }
    analytics_alerts {
        BIGINT id PK
        VARCHAR author
        VARCHAR task_name
        INT stagnant_days
        DATE as_of
        VARCHAR status
    }
    agent_action_logs {
        BIGINT id PK
        VARCHAR actor_email
        VARCHAR actor_role
        VARCHAR action_type
        VARCHAR status
    }
    agent_action_log_shares {
        VARCHAR actor_email PK
        TIMESTAMP shared_at
        TIMESTAMP expires_at
    }
    handover_delegations {
        BIGINT id PK
        VARCHAR delegator_author
        VARCHAR delegate_uid
        VARCHAR project_id
        DATE start_date
        DATE end_date
        VARCHAR status
    }
    audit_cleanup_requests {
        BIGINT id PK
        TIMESTAMP cutoff_at
        INT record_count
        VARCHAR status
        VARCHAR decided_by
        INT deleted_count
    }
```

說明：
- 日報的語意內容在 Qdrant；SQL 只放可統計的欄位（進度、優先度、是否卡關）。
- `audit_cleanup_requests`（操作紀錄清理請求）沒有關聯其他表，它依時間截止點刪除 `agent_action_logs`，並需主管確認。
- 各表的狀態欄位：工單、提醒、操作紀錄、委託、清理請求與到職日提案都有各自的狀態流程，見 `schema.sql` 的註解。

## 3. 一則聊天訊息怎麼被處理

```mermaid
flowchart LR
    A["使用者送出訊息"] --> B{"JWT 有效且角色<br/>DEVELOPER / MANAGER？"}
    B -- "否" --> X1["403 拒絕"]
    B -- "是" --> C{"含 prompt<br/>injection？"}
    C -- "是" --> X2["安全攔截<br/>不呼叫語言模型"]
    C -- "否" --> D{"受控操作？<br/>分享紀錄 / 到職日 /<br/>IT 工單 / 交接 Issue"}
    D -- "是" --> H["提出草稿 → 使用者確認 → 才執行<br/>草稿只屬於登入者本人"]
    D -- "否" --> E{"規則可直接判斷？"}
    E -- "是：統計、提醒、停滯、<br/>趨勢、新人流程" --> V["SQL 與程式計算<br/>不呼叫語言模型"]
    E -- "是：交接摘要" --> W["SQL 取資料<br/>語言模型產生交接建議"]
    E -- "是：新人導引" --> R
    E -- "否" --> G["語言模型<br/>意圖分類"] --> R["RAG 檢索<br/>依意圖選向量庫<br/>權威文件、日報依角色過濾"]
    R --> T["語言模型依檢索內容回答<br/>附上引用來源"]
    H --> U["回傳結果與確認卡片"]
    V --> U
    W --> U
    T --> U
```

說明：
- 統計、提醒、停滯、趨勢、新人流程由規則與 SQL 處理，不呼叫語言模型，回應在 0.1 秒內（12/9、12/13 實測）。交接摘要的資料來自 SQL，但「交接建議」由語言模型產生，所以需要數秒。新人導引由規則判定意圖，但回答仍需檢索文件並呼叫語言模型。其餘問題才需要語言模型分類。
- 受控操作（建立工單、分享紀錄、建立 GitHub Issue、核准到職日）一律「提出草稿 → 使用者確認 → 才執行」，並寫入操作紀錄。
- 這張圖是高階流程；處理順序以 `ChatAssistantService.respondInternal` 為準。
