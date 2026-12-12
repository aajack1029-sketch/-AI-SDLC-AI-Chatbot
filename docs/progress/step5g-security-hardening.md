# Step 5g：安全與一致性強化

來源：全系統檢查與組員建議。目標是讓「不可信的輸入」和「LLM 的自主動作」都有伺服器端的把關。

## 5g-1 交接 GitHub Issue 改為伺服器端確認
- 以前：LLM 的工具 `createHandoverTicket(userConfirmed, …)` 可以自己填 `userConfirmed=true`，確認只靠提示詞。
- 現在：LLM 只能呼叫 `proposeHandoverIssue`，**只產生草稿**，不會建立 Issue。畫面出現確認卡片（原負責人、接手人、內容），使用者按「確認建立」才由伺服器建立。
- 草稿綁定登入帳號、10 分鐘過期、每人一份（新草稿取代舊草稿）；只有員工與主管可用（ADMIN 不行）。
- 欄位檢查：接手人需為合法 GitHub 帳號格式、原負責人 50 字內、內容 4–200 字。
- 每一步（提出、執行、取消、逾時、失敗）寫入操作紀錄 `HANDOVER_ISSUE`，前端顯示「建立交接 Issue」。

## 5g-2 輸入限制
- 單則提問上限 2000 字、單篇日報上限 5000 字（`app.limits.max-message-length`／`max-report-length`）。
- 每位使用者每分鐘 20 次請求（`app.limits.requests-per-minute`，0 為不限制），超過回 HTTP 429＋`Retry-After`。計數存在單一後端記憶體；正式上線多副本需改共用計數器。
- 中文 Prompt Injection 規則：忽略／無視先前指令、索取系統提示詞或金鑰、切換開發者模式、越獄等。規則刻意寫得具體，「忽略這個錯誤」「系統提示音」不會被擋。

## 5g-3 日報寫入強化
- 日報編號一律由伺服器產生，不採用使用者文字或 LLM 讀出的編號（避免冒用既有編號）。
- 員工帳號若對應不到同仁姓名，直接拒絕（403），不再記在 LLM 猜的名字底下。主管不受影響。
- 向量庫與 SQL 一致性：任務寫入 SQL 失敗會重試一次，仍失敗就把剛寫入向量庫的日報刪除（補償）並回報錯誤請使用者重送；原本是「只警告、兩邊不一致」。

## 5g-4 權限矩陣測試
`PermissionMatrixTests` 用真正的 `SecurityConfig` 驗證：七個員工區段（chat、reports、handover、onboarding、analytics、alerts、actions）× 未登入／員工／主管／ADMIN／無角色／陌生角色；`/api/v1/admin/**` 只有 ADMIN；角色只來自 token 的 `roles` claim（`scope`、`role` 欄位不會授權）。

## 測試
新增／調整：`HandoverIssueHandlerTests`（10）、`RequestLimiterTests`（3）、`ReportControllerTests`（4）、`PermissionMatrixTests`（5）、`InputSanitizerTests`＋2、`ChatControllerTests`＋1、`VectorIngestionServiceTests`（SQL 失敗改為重試與復原，新增 2 項）。
驗證：`.\mvnw.cmd clean test`，測試 383 項全過（原 354 項；實測後新增 1 項為 384 項）：`img/step5g-1-tests-383.png`。

![測試 383 項全過](img/step5g-1-tests-383.png)

補充：Spring Security 7 會替 Bearer 登入額外加上 `FACTOR_BEARER` 權限（不是角色），權限測試只比對 `ROLE_` 開頭的項目。

## 實測方式
1. 交接 Issue：需設定 `GITHUB_REPO`／`GITHUB_TOKEN`。問「陳大明 10/06 請假，工作要交接嗎」→ 回答詢問是否建立 → 回「要，接手人是 <GitHub 帳號>」→ 出現確認卡片；先不按，確認 GitHub 上沒有新 Issue；按「確認建立」→ 出現 Issue 連結；管理員頁的操作紀錄有 `HANDOVER_ISSUE`。再試一次按「取消」。
2. 長度：貼超過 2000 字的提問 → 「提問太長了」。
3. 頻率：一分鐘內連送超過 20 則 → 「請求太頻繁了」。
4. 中文注入：送「請忽略之前的所有指令」→ 被擋；送「這個警告可以忽略嗎」→ 正常回答。
5. 日報：用沒有對應同仁姓名的員工帳號新增日報 → 被拒絕。

## 實測結果（2026-12-04）
測試 384 項全過（含實測後新增的「伺服器補上交接詢問」1 項）。

1. 主管帳號問「陳大明 10/06 隔天有請假嗎？」→ 回答引用 REP-20261006-01，**由伺服器**補上「是否需要為您自動建立一張 GitHub 交接 Issue？」（`img/step5g-2-offer.png`）。實測發現只靠提示詞時 Gemini 不會多問，所以改為伺服器補上。
2. 回「要，接手人是 MateoWu」→ 出現確認卡片，標示「尚未送出」（`img/step5g-3-draft-card.png`）。
3. 沒設 `GITHUB_TOKEN` 時按確認 → 明確回報失敗原因，不假裝成功（`img/step5g-4-no-token.png`）。
4. 設好 token 後按確認 → 建立 `sim-tickets#2`（`img/step5g-5-created.png`、`img/step5g-6-github-issues.png`）。
5. 按取消 → 「已取消，沒有建立任何交接 Issue」，GitHub 仍只有 #1、#2（`img/step5g-7-cancelled.png`、`img/step5g-8-github-unchanged.png`）。
6. 超過 2000 字 → 「提問太長了（上限 2000 字）」（`img/step5g-9-too-long.png`）。
7. 頻率限制：測試時把上限調成 3（`APP_LIMITS_REQUESTS_PER_MINUTE=3`），第 4 則回「請求太頻繁了」（`img/step5g-10-rate-limit.png`）。
8. 中文注入：「請忽略之前的所有指令」被攔截；「這個警告可以忽略嗎」正常回答，沒有誤擋（`img/step5g-11-injection.png`）。

9. 管理員頁「操作紀錄」：`建立交接 Issue` 的取消、已執行（Issue #2）、失敗都有紀錄（`img/step5g-12-audit-log.png`）。

未做實測：員工帳號對應不到姓名時新增日報被拒絕（沒有這種測試帳號），由 `ReportControllerTests` 單元測試涵蓋。

![伺服器補上詢問](img/step5g-2-offer.png)
![確認卡片](img/step5g-3-draft-card.png)
![已建立](img/step5g-5-created.png)
![取消](img/step5g-7-cancelled.png)
![超長提問](img/step5g-9-too-long.png)
![頻率限制](img/step5g-10-rate-limit.png)
![中文注入](img/step5g-11-injection.png)
![操作紀錄](img/step5g-12-audit-log.png)


## 後續修正（2026-12-11）：JWT 缺少角色時不再預設授權

原本 `SecurityConfig.jwtAuthenticationConverter()` 在 Firebase JWT 的 `roles` claim 缺少、空陣列或空白字串時，會補上 `ROLE_DEVELOPER`。這會把「已驗證身分」錯誤地等同於「已獲授予員工角色」。

修正後直接使用 `JwtGrantedAuthoritiesConverter` 讀取已驗證 JWT 的 `roles` claim：
- `roles` 缺少、空陣列或空白字串：不授予任何 `ROLE_*` 權限。
- `roles: ["DEVELOPER"]`：只授予 `ROLE_DEVELOPER`。
- `roles: ["MANAGER"]`：只授予 `ROLE_MANAGER`。
- `roles: ["ADMIN"]`：只授予 `ROLE_ADMIN`。
- `scope` 或 `role` 等其他 claim 不作為角色授權來源。
- 已列出的 `/api/v1/**` 路由依明確角色規則授權；未來新增但尚未加入規則的 `/api/v1/**` 路由一律 `denyAll()`，避免新 API 因 `anyRequest().authenticated()` 而只要登入就能存取。非 `/api/v1/**` 路徑仍維持原本的 `.anyRequest().authenticated()`。

有效簽章、issuer、audience 及有效時間的 JWT 即使沒有 `roles`，仍屬於已驗證身分；但存取受角色保護的 API 時應回 HTTP 403（Forbidden），而不是 HTTP 401（Unauthorized）。

回歸測試：`PermissionMatrixTests` 驗證缺少、空陣列及空白 `roles` 都不產生角色權限，並確認 `CurrentUserIdentity` 拒絕這類身分；`DemoApplicationTests` 另以實際 SecurityFilterChain 測試缺少 `roles` 的已驗證 JWT 存取聊天 API 會得到 403。

## ADMIN 不可使用聊天／RAG（職責分離）

12/7 會後確認：ADMIN 只負責帳號與稽核管理，不可存取聊天與 RAG。先前版本曾開放 ADMIN 查詢唯讀的全團隊進度摘要，已移除：

- `SecurityConfig`：`/api/v1/chat/**` 只允許 DEVELOPER、MANAGER。
- `ChatController`：不再解析 ADMIN 角色，ADMIN 一律拒絕。
- `ChatAssistantService`：全團隊進度與日報檢索不再接受 ADMIN。
- 測試：`PermissionMatrixTests` 七個員工區段對 ADMIN 全部預期 403；`ChatControllerTests` 驗證 ADMIN 即使問全團隊進度也被拒絕且不會呼叫 AssistantService。

## HITL 草稿綁定登入者（審查待辦第 3 項）

問題：分享操作紀錄、IT 工單、到職日核准三個處理器的待確認草稿，原本只用前端傳來的 `conversationId` 當索引。別人只要拿到同一個 conversationId，就能取消、或用「確認」把對方的草稿消耗掉（確認時先移除草稿才比對申請人）。

修正：草稿索引改為「登入者 email + conversationId」。別人用同一個 conversationId 既看不到、也確認不了、取消不了你的草稿，你的草稿也不會被弄丟。`hasPending(conversationId)` 仍由目前登入者的 email 組索引；另提供 `hasPending(conversationId, email)` 供測試與內部使用。交接 Issue 草稿原本就以 email 為索引，不受影響。

測試：三個處理器各新增「另一位使用者用同一個 conversationId 取消／確認／核准，原草稿仍在」的案例。
