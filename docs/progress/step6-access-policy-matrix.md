# 資料來源 × 角色 權限矩陣

對應審查待辦第 4 項。本文件記錄權限矩陣與團隊的決定（12/13）：**GitHub 事件全員可看（A2）**、**權威文件依角色分級（B2）**。這張表可以直接放進簡報的權限頁。

## 一、行為（以決定後的實作為準）

| 資料來源 | DEVELOPER | MANAGER | ADMIN | 實作位置 |
| --- | --- | --- | --- | --- |
| 同仁日報（RAG 檢索） | 只能查自己的（`role_access` 為 DEVELOPER／PUBLIC，且作者等於自己） | 全部（MANAGER／DEVELOPER／PUBLIC） | 禁止使用聊天 | `ChatAssistantService.buildDailyReportsSearchRequest` |
| 全團隊進度、停滯偵測、趨勢 | 只能查自己 | 全部同仁 | 禁止 | `analytics/*` |
| 交接摘要 | 自己的；他人的需有效授權（委託人、代理人、專案、有效日期） | 全部 | 禁止 | `report/*`、`handover_delegations` |
| 權威知識庫文件（環境配置、IP、部署 SOP） | 依文件的 `role_access`：可看 PUBLIC、DEVELOPER | 可看 PUBLIC、DEVELOPER、MANAGER | 禁止 | `ChatAssistantService.knowledgeDocsSearchRequest`、`VectorIngestionService` |
| 公司制度、到職 SOP | 沒有角色過濾（目前內容皆為一般制度） | 同左 | 禁止 | 同上 |
| GitHub SDLC 事件（commit、Issue、PR） | 全部可看（刻意不分級） | 全部可看 | 禁止 | `GitHubSdlcService`、`GitHubEventFilters` |
| 建立交接 Issue、IT 工單、分享操作紀錄 | 可，需本人確認 | 可，需本人確認 | 禁止 | `actions/*`、`itsupport/*` |
| 核准新人到職日 | 不可 | 可 | 禁止 | `onboarding/StartDateApprovalHandler` |

## 二、決定與理由

### 決定 A：GitHub 事件全員可看（A2）
團隊與指導老師討論時，確定同事之間可以直接交接，不必經過主管。同事彼此本來就需要看到對方的 commit、Issue、PR 才能接手工作，所以不限制員工查詢他人的 GitHub 活動。

這是刻意的取捨，簡報上要說清楚：**日報是個人工作紀錄，員工只能看自己的；GitHub 事件是團隊共享的開發活動，全員可看。** 交接情境下，員工也能透過授權（`handover_delegations`）查看指定同事的交接摘要。

### 決定 B：權威文件依角色分級（B2）
每份權威文件在 `knowledge_docs.json` 標註 `role_access`：

| 值 | 可以看的人 |
| --- | --- |
| `PUBLIC` | 員工、主管 |
| `DEVELOPER` | 員工、主管（目前測試機環境文件使用此值） |
| `MANAGER` | 只有主管 |

- 文件沒有標註時，預設為 `MANAGER`（最嚴格），避免新增文件時忘了標註而意外公開。
- 標註的值不是以上三種時，後端啟動會失敗並指出是哪份文件，不會默默略過。
- 檢索時依登入者角色過濾；ADMIN 本來就不可使用聊天。
- 已匯入 Qdrant 的舊資料沒有 `role_access`，重啟後端時會以相同的文件編號重新匯入並補上（若停用了啟動匯入，需要手動重新匯入一次）。

### 決定 C：ADMIN
ADMIN 只負責帳號管理，禁止使用聊天與 RAG（12/12 已實作並合併，PR #39）。

## 三、測試

- `VectorIngestionServiceTests`：缺少值時為 MANAGER、值不合法時失敗、內建的 `knowledge_docs.json` 每筆都有合法的 `role_access`。
- `ChatAssistantServiceTests`：員工查詢只會帶 PUBLIC 與 DEVELOPER 的過濾條件、主管多一個 MANAGER、ADMIN 與未知角色被拒絕。

## 四、已知限制

- 目前只有一份權威文件，且只標為 DEVELOPER；MANAGER 專用文件的實際檢索行為只有過濾條件的單元測試，尚未有真實 Qdrant 的端到端驗證。
- 員工查不到主管專用文件時，回答會是「找不到相關文件」，不會說明是權限不足（避免洩漏文件存在）。

## 五、RBAC 架構圖與 CRUD 矩陣（12/17）

![RBAC 權限架構與 CRUD 矩陣](../img/architecture-rbac.png)

圖的來源是 `docs/img/architecture-rbac.svg`。內容依 `SecurityConfig`、各 Controller 與服務層整理（C 新增、R 讀取、U 修改／核准／確認、D 刪除／撤銷／收回；「—」表示不允許或目前沒有這項操作）：

| 資料（路由） | DEVELOPER | MANAGER | ADMIN |
| --- | --- | --- | --- |
| 同仁日報（`/reports/ingest`、`/chat`） | C R：新增與查詢自己的 | C R：新增與查詢全部 | — |
| 權威知識文件（`/chat`） | R：PUBLIC、DEVELOPER 文件 | R：再加 MANAGER 專用文件 | — |
| GitHub SDLC 事件（`/chat`） | R：全員可看 | R：全員可看 | — |
| 進度分析（`/analytics`） | R：只看自己 | R：全部同仁 | — |
| 交接摘要（`/handover`、`/chat`） | R：自己的，加上被授權的 | R：全部 | — |
| 交接代理委託（`/handover/delegations`） | D：撤銷自己發出的委託 | D：撤銷自己發出的委託 | — |
| 停滯提醒、收件匣（`/alerts`、`/inbox`） | R U：看與確認自己的 | C R U：全部；可手動執行偵測 | — |
| 新人導引進度（`/onboarding`） | R U：自己的進度 | R U：自己的進度 | — |
| 新人到職日核准（`/chat`） | — | U：核准或駁回（需確認） | — |
| IT 工單、交接 GitHub Issue（`/chat`） | C：草稿，本人確認後建立 | C：草稿，本人確認後建立 | — |
| 操作紀錄（`/actions`、`/chat`） | C R D：查自己的；分享（在聊天中）、收回分享 | R：自己的，加上已分享的員工 | — |
| 操作紀錄清理（`/actions/cleanup`） | — | C R U D：提出與查看，核准後才刪除 | — |
| 使用者帳號（`/admin`） | — | — | C R U：建立、列出、改角色（不能改自己） |
| 系統監控（`/monitoring`） | — | R：只有主管 | — |

說明與限制：
- 路由層（`SecurityConfig`）只決定「能不能進這組路由」；「看得到誰的資料」由服務層與檢索過濾再檢查一次。表中標 R 且寫「自己的」的項目，員工若指定他人，會被拒絕或查不到資料。
- 目前沒有修改或刪除日報、權威文件的 API：日報只能新增，文件在啟動時匯入；代理委託由資料檔匯入，只能撤銷，撤銷只把狀態改成 REVOKED，紀錄保留（收回分享與核准清理才是真的刪除）。
- 聊天中的寫入動作（IT 工單、交接 Issue、分享操作紀錄、核准到職日）先出草稿、本人確認、10 分鐘逾時；清理逾期操作紀錄是主管在面板上核准或駁回，沒有逾時。
- 這張矩陣是從程式碼讀出來的整理，**不是逐格的自動化測試**；已有測試的部分見上一節「三、測試」。
- ADMIN 只能使用 `/admin`，聊天、日報、監控都不行；MANAGER 不能進 `/admin`。
