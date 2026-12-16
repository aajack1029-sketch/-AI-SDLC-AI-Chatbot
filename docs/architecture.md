# 系統架構、資料庫關聯與請求流程

簡報用的圖片在 `docs/img/`：`architecture-overview.png`、`architecture-erd.png`、`architecture-chat-flow.png`（由本文的 Mermaid 產生，修改圖時請同步更新）。另有報告用的 `architecture-orchestration.png`（手繪 SVG：`architecture-orchestration.svg`，修改時請改 SVG 後重新輸出 PNG）。

本文件的圖都以 Mermaid 撰寫，GitHub 會直接顯示成圖。內容依 `AppConfig.java`、`ChatAssistantService.java` 與 `schema.sql` 整理（2026-12-14）。專案內的資料皆為模擬資料。

## 0. 中央協調架構（報告用總覽）

![中央協調架構](img/architecture-orchestration.png)

怎麼讀這張圖：

1. 使用者的問題先經過**安全與權限檢查**（JWT 登入與角色、輸入過濾、請求頻率限制）。
2. **中央協調核心**（`ChatAssistantService`）先用規則判斷問題類型（關鍵字、句型、日期、人名）；規則判斷不出來，才請 LLM 做意圖分類，再分派給對應的處理器。
3. 處理器分五大類；各處理器**彼此不互相呼叫**，所以流程可追蹤、可測試。這是中央協調，不是多 Agent 網狀通訊。
4. 會寫入或對外的動作（建立 IT 工單、建立交接 Issue）一律先出確認卡片，使用者確認才執行，並寫入稽核紀錄。
5. 停滯提醒、稽核清理、GitHub 事件同步是**排程自動執行**，不經分派。
6. 資料層混合 SQL（H2）、Qdrant 向量庫（6 個 collection）與 ChatMemory；LLM 可在 Gemini 與 Ollama 之間切換。

與程式對照的幾個細節：圖中的處理器是歸類後的名稱，實際處理器有 9 個以上（另有到職日核准、稽核分享、提醒查詢等）；日報查詢（DAILY_STATUS）走 RAG，交接摘要（HANDOVER_SUMMARY）才走交接處理器。測試數量為 2026-12-16 的數字（後端 496、前端 27），之後有變動請一併更新。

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

## 4. IT 工單流程（提出草稿 → 確認 → 建立）

對應程式：`ItTicketRules`（規則）、`ItTicketHandler`（流程）、`TicketIssueSync`（GitHub Issue 同步）。草稿只存在後端記憶體，以「登入者 email + 對話識別碼」為索引，10 分鐘過期。

```mermaid
flowchart TD
    A["使用者輸入<br/>例：開 IT 工單：筆電無法連上 VPN"] --> B{"問的是工單流程？<br/>（有疑問字眼、沒有冒號描述、<br/>不是以開／申請開頭）"}
    B -- "是" --> Q["直接回答流程<br/>不建立草稿、不寫入工單"]
    B -- "否" --> C{"目前有待確認草稿，<br/>且這句是『確認建立』或『取消』？"}
    C -- "取消" --> X["丟棄草稿<br/>操作紀錄：CANCELLED"]
    C -- "確認" --> D{"登入者與草稿申請人相同？"}
    D -- "否" --> X2["拒絕，操作紀錄：CANCELLED<br/>草稿不會被別人確認"]
    D -- "是" --> E["建立 IT 工單（狀態 OPEN）"]
    E --> F{"建立成功？"}
    F -- "否" --> X3["回報失敗<br/>操作紀錄：FAILED"]
    F -- "是" --> G["（若啟用）同步建立 GitHub Issue<br/>失敗也不影響工單"]
    G --> H["回覆工單編號<br/>操作紀錄：EXECUTED"]
    C -- "否" --> I{"描述夠清楚？<br/>（至少 4 字、不超過上限）"}
    I -- "否" --> J["請使用者補充問題描述"]
    I -- "是" --> K["關鍵字粗分類<br/>帳號與權限／網路與 VPN／設備／軟體／其他"]
    K --> L["顯示草稿與確認卡片（尚未建立）<br/>操作紀錄：PROPOSED<br/>10 分鐘後逾時 → EXPIRED"]
    L -. "使用者回覆" .-> C
```

重點：
- 沒有「確認建立」就不會建立任何工單；取消、逾時、被新草稿取代都會留下操作紀錄。
- 分類只是方便 IT 分流，不影響是否建立。
- 「交接工單」屬於交接 Issue 流程（下一節），不是 IT 工單。

## 5. 交接流程

交接有兩條路：**查交接摘要**（唯讀）與**建立交接 GitHub Issue**（有副作用，需確認）。

### 5.1 查交接摘要

對應程式：`HandoverIntentRules`、`HandoverChatHandler`、`HandoverService`、`HandoverDelegationRepository`。

```mermaid
flowchart TD
    A["使用者詢問<br/>例：幫我整理我的交接摘要"] --> B["規則判斷為交接摘要<br/>（整理／列出…交接、待辦、未完成）"]
    B --> C{"問題中指名哪一位同仁？"}
    C -- "沒有指名" --> OWN["查自己的任務"]
    C -- "指名" --> R{"登入角色"}
    R -- "主管" --> ALL["可查任何同仁"]
    R -- "員工，指名的就是自己" --> OWN
    R -- "員工，指名他人" --> DEL{"有有效的代理授權？<br/>（委託人、代理人、專案、有效日期）"}
    DEL -- "否" --> DENY["回覆權限不足 RBAC_DENIED<br/>員工只能查自己的交接摘要"]
    DEL -- "是" --> SCOPE["只取授權範圍內的專案與日期<br/>去除個人請假等敏感內容<br/>寫入讀取稽核紀錄"]
    OWN --> SQL["SQL 取任務：合併重複、<br/>依優先度排序（預設最近 14 天）"]
    ALL --> SQL
    SCOPE --> SQL
    SQL --> FACT["程式排版：任務數、完成／進行中／卡關／未開始"]
    FACT --> LLM["語言模型只補『交接建議』<br/>不經手任何統計數字"]
    LLM --> OUT["回覆交接摘要<br/>建議產生失敗時只回 SQL 統計結果"]
```

重點：數字全部由 SQL 計算；員工預設只能看自己，看他人需要有效的代理授權，沒有指定日期時預設查最近 14 天。

### 5.2 建立交接 GitHub Issue

對應程式：`HandoverIssueHandler`、`SdLcActionTools`。語言模型只能「提出草稿」，不能自己建立。

```mermaid
flowchart TD
    A["使用者要求建立交接 Issue<br/>原負責人、接手人 GitHub 帳號、交接內容"] --> B{"登入者是員工或主管？"}
    B -- "否（ADMIN／無角色）" --> X1["拒絕 RBAC_DENIED"]
    B -- "是" --> C{"欄位檢查<br/>原負責人 ≤ 50 字<br/>GitHub 帳號格式正確<br/>內容 4～200 字"}
    C -- "不通過" --> X2["告知哪裡不對，請使用者補正<br/>不建立草稿"]
    C -- "通過" --> D["建立草稿並顯示確認卡片（尚未建立）<br/>操作紀錄：PROPOSED<br/>草稿綁定登入者、10 分鐘過期"]
    D --> E{"使用者的下一步"}
    E -- "按『取消』" --> X3["丟棄草稿<br/>操作紀錄：CANCELLED"]
    E -- "超過 10 分鐘" --> X4["草稿失效<br/>操作紀錄：EXPIRED"]
    E -- "按『確認建立』" --> F["呼叫 GitHub 建立 Issue"]
    F --> G{"建立成功？"}
    G -- "是" --> H["回覆 Issue 連結<br/>操作紀錄：EXECUTED"]
    G -- "否" --> I["回覆失敗原因<br/>操作紀錄：FAILED"]
```

重點：確認動作由登入者在卡片上執行，後端再檢查角色；新草稿會取代舊草稿並留下紀錄。

圖片版（簡報用）在 `docs/img/`：`flow-it-ticket.png`、`flow-handover-summary.png`、`flow-handover-issue.png`。

## 6. 系統監控與待辦中心（審查待辦 12、14，後加）

這兩項在 §0 的協調架構圖完成之後才加入，**圖上沒有畫**；簡報要說明時請用下表。

| 功能 | API | 誰能用 | 資料來源 | 說明文件 |
|---|---|---|---|---|
| 系統監控 | `GET /api/v1/monitoring/summary` | 只有主管 | 聊天請求結束時記在記憶體的統計（最近 500 次，不含內容與使用者身分） | `docs/progress/step9-monitoring.md` |
| 待辦中心 | `GET /api/v1/inbox` | 主管、員工（各看各的） | 現有的到職日提案、停滯提醒、新人導引進度（只讀取） | `docs/progress/step10-inbox.md` |

兩者都不新增資料表，所以 §2 的 ERD 沒有變動。

