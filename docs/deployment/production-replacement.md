# 正式上線替換方案（外部服務 → 地端）

> 團隊決議（2026-12-02）：**專題展示與測試階段先允許連線外網**，以確保完整呈現 Multi-Agent 跨系統執行與 LLM 推理能力；**正式上線**時，所有外部服務依本文件替換為地端／內網方案，資料不離開公司網路。
> 本文件是「系統設計規格書」中「正式上線替換方案」的內容。

## 替換對照

| 項目 | 展示／測試階段（現況） | 正式上線 | 目前對應的程式 | 替換方式 |
|---|---|---|---|---|
| LLM（回答、意圖分類、日報抽取） | Google Gemini（Spring AI） | 地端 Ollama 或 vLLM（OpenAI 相容 API） | Spring AI 的 ChatModel 設定、`LlmIntentClassifier` | 換 Spring AI starter 與模型位址／名稱；提示詞與結構化輸出需用地端模型重新驗證準確率（沿用 `intent_testset.json`） |
| Embedding | Gemini Embedding（`GeminiDeveloperEmbeddingModel`） | 地端 embedding 模型（例如經 Ollama／vLLM 提供） | `GeminiDeveloperEmbeddingModel`、Qdrant collection 維度 | 換 EmbeddingModel；**向量維度不同需重建 Qdrant collection 並重新匯入** |
| 工單與交接 Issue | GitHub Issues（`TicketIssueSync`、`SdLcActionTools`） | 地端 GitLab 或 Jira | `TicketIssueSync`（5e）、`SdLcActionTools`（交接 Issue） | 把這兩個元件換成對應 API 的實作（GitLab Issues API／Jira REST），介面與「確認卡片 → 建立」流程不變 |
| GitHub 事件同步（Commit／PR／Issue 進知識庫） | GitHub API／MCP | GitLab（Webhook／API） | `GitHubEventSyncService`、`GitHubMcpClient` | 改接 GitLab 事件；資料欄位對應到同一套 Qdrant payload |
| 身分驗證 | Firebase Authentication（Google 雲端） | 公司 SSO（OIDC／LDAP）或自架 Keycloak | `SecurityConfig` 的 JWT 驗證（issuer、audience、`roles` claim） | 只要新的 IdP 簽出同樣語意的 JWT（含 `roles` 與 email）即可，只改 issuer／JWKS 設定；後台使用者管理（5f）要改成呼叫新 IdP 的管理 API |
| 向量資料庫 | Qdrant（本機／容器） | 內網 Qdrant | `app.qdrant.*` | 只改位址與 API key |
| SQL | H2 檔案資料庫 | 內網 PostgreSQL／MariaDB | `schema.sql`、`JdbcClient` | 換 JDBC 連線；`schema.sql` 已避免 H2 專屬語法，上線前需在目標資料庫完整跑一次；加每日備份 |

## 切換原則
1. 每個外部服務都放在**單一元件**後面（Gemini 在 Spring AI 設定、GitHub 在 `TicketIssueSync`／`SdLcActionTools`、Firebase 在 `SecurityConfig` 與 `FirebaseAdminGateway`），替換不需要動 agent 路由、權限、確認卡片與稽核紀錄。
2. 所有外部串接預設關閉或由環境變數提供 token／位址，不寫進程式或 Git。
3. 切換前後都跑同一套驗證：`.\mvnw.cmd clean test`、意圖分類準確率（`intent_testset.json`）、各 Step 的實測流程。
4. 資料保留與稽核規則不因替換改變（操作紀錄僅本人可見、經要求才分享、保留 45 天、經主管確認才清理）。

## 上線前還需確認（見 `docs/progress/open-questions.md`）
- 地端模型的硬體需求與回答品質是否足夠。
- 內網 HTTPS／網域與憑證。
- 正式資料庫與備份：規劃見 [onprem-deployment-and-backup.md](onprem-deployment-and-backup.md)（備份與還原腳本在 `infra/onprem/`，尚未實機驗證）。
