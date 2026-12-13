# 資料來源 × 角色 權限矩陣（草案，待團隊決定）

對應審查待辦第 4 項。本文件分兩部分：**目前程式實際的行為**（已逐項對照程式碼），以及**需要團隊決定的規則**。決定後再實作過濾與測試，這張表也可以直接放進簡報的權限頁。

## 一、目前實際行為

| 資料來源 | DEVELOPER | MANAGER | ADMIN | 實作位置 |
| --- | --- | --- | --- | --- |
| 同仁日報（RAG 檢索） | 只能查自己的（`role_access` 為 DEVELOPER／PUBLIC，且作者等於自己） | 全部（MANAGER／DEVELOPER／PUBLIC） | 禁止使用聊天 | `ChatAssistantService.buildDailyReportsSearchRequest` |
| 全團隊進度、停滯偵測、趨勢 | 只能查自己 | 全部同仁 | 禁止 | `analytics/*` |
| 交接摘要 | 自己的；他人的需有效授權（委託人、代理人、專案、有效日期） | 全部 | 禁止 | `report/*`、`handover_delegations` |
| 權威知識庫文件（環境配置、IP、部署 SOP） | **沒有角色過濾**，檢索得到就會回答 | **沒有角色過濾** | 禁止 | `ChatAssistantService.buildContext`（只依專案 ID 篩選） |
| 公司制度、到職 SOP | 沒有角色過濾（目前內容皆為一般制度） | 同左 | 禁止 | 同上 |
| GitHub SDLC 事件（commit、Issue、PR） | **沒有角色過濾**，可依任何作者查詢 | **沒有角色過濾** | 禁止 | `GitHubSdlcService`、`GitHubEventFilters` |
| 建立交接 Issue、IT 工單、分享操作紀錄 | 可，需本人確認 | 可，需本人確認 | 禁止 | `actions/*`、`itsupport/*` |
| 核准新人到職日 | 不可 | 可 | 禁止 | `onboarding/StartDateApprovalHandler` |

## 二、發現的落差

1. **GitHub 事件可以繞過日報的隱私規則。** 日報只讓員工看自己的，但員工問「某某人最近 commit 了什麼」，會直接從 GitHub 事件得到同事的工作內容。
2. **權威知識庫文件沒有分級。** 目前唯一的文件是測試機 IP 與部署 SOP，任何已登入的員工都查得到。資料本身沒有 `role_access` 欄位，所以現在要限制也沒有依據。

## 三、需要團隊決定

### 決定 A：GitHub 事件，員工可以查到什麼？

- **A1（建議）**：員工可以查「與人無關的專案事實」，例如某個 Issue、PR 的狀態、標題、編號、標籤。如果問題指定了**其他人**為作者，員工會被拒絕（回 RBAC_DENIED），主管不受限。員工查自己的事件不受限。
- **A2**：全員可看全部事件，視為團隊透明，同時在簡報說明這是刻意的取捨。
- **A3**：員工只能查自己的事件。最嚴格，但員工無法查 Issue 狀態，實用性低。

建議 A1：日報的隱私邏輯和 GitHub 一致，又不會讓員工查不到專案狀態。要實作的是在 `GitHubEventFilters.author` 不等於自己時拒絕，範圍小、好測。

### 決定 B：權威文件要不要分級？

- **B1（建議）**：維持全體員工可讀，因為環境配置本來就是工作需要。不加過濾，但在文件與簡報說明「權威文件為工程資料，全體員工可讀；機密資訊不放入知識庫」。
- **B2**：在 `knowledge_docs.json` 每筆文件加 `role_access`（PUBLIC／DEVELOPER／MANAGER），檢索時依角色過濾，並在入庫時寫進 metadata。這樣之後新增文件才有依據。

如果要在口試前有明確的交代，B2 比較完整；若時間有限，B1 加上說明也站得住腳。

### 決定 C：ADMIN
已確認：ADMIN 只負責帳號管理，禁止使用聊天與 RAG（12/12 已實作並合併，PR #39）。

## 四、決定後的實作範圍（預估）

| 決定 | 工作 | 測試 |
| --- | --- | --- |
| A1 | 在 GitHub 事件查詢流程，員工指定他人為作者時回 RBAC_DENIED | `ChatAssistantServiceTests` 增加員工／主管對他人作者的案例 |
| B2 | 文件加 `role_access`、入庫寫入 metadata、檢索加過濾 | 入庫與檢索測試，各角色各一組 |
| 兩者 | 更新本文件與 README 權限說明 | 權限矩陣測試補一列 |
