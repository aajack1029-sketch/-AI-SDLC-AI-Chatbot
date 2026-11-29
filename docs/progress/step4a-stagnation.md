# Step 4a：停滯任務偵測（Analytics Agent 第一段）

對應設計 PDF 的 Analytics & Bottleneck Agent：找出「同一件事一直卡在那裡」的任務。

## 為什麼要補資料
原本 72 份模擬日報、215 個任務，**沒有任何任務名稱重複**（用交接摘要的相似度規則也只有 2 組、且都是 0%→100%），而且最新一份停在 11/02，所以做不出停滯偵測。依你的選擇，另外補一份**標示「（模擬補充資料）」**的日報：`Data/mock_daily_supplement.json`（20 份、2026-11-09～11-27，5 位同仁），內含刻意設計的情境：
- 陳大明「整合 SSO 登入流程」：30%→35%，且最近兩次卡關（等後端規格）
- 黃雅婷「追蹤滲透測試報告修補」：50%→55%，連續卡關
- 林小華「調整 Qdrant 備份排程」、李哲宇「調校 Embedding 切塊策略」：進度幾乎不動
- 張威廉「API Gateway 速率限制」、李哲宇「擴充 RAG 評估題庫」：進度正常（不應被標記）
原有 72 份不動。補充資料**只進 SQL**（`SupplementReportLoader`，開關 `app.sql.import-supplement`），不進 Qdrant，所以日報檢索問答不會看到它們。

## 判斷規則（全由程式計算，不經過 LLM）
同一件任務（名稱相似，沿用交接摘要的比對規則）在近 21 天內，且尚未完成：
1. **NO_PROGRESS**：至少回報 3 次、跨度 ≥ 7 天，進度增加不到 10 個百分點。
2. **BLOCKED**：最近連續兩次回報都標記卡關。
基準日預設為所選同仁「最新一份日報」的日期（資料不是今天的也能分析）。排序：有卡關的優先，再依停滯天數。

## 權限
員工只能看自己的；主管可看全部同仁或指定某人。員工查別人 → 被擋（`RBAC_DENIED`）。

## 使用方式
- 聊天：「哪些任務停滯了？」「陳大明有哪些任務停滯？」（新意圖 `ANALYTICS_STAGNATION`，由規則判斷、不經 Gemini；前端新增「📉 停滯任務」快速按鈕）
- API：`GET /api/v1/analytics/stagnation?author=&asOf=`（DEVELOPER／MANAGER）

## 順手修正
IT 工單草稿過期後只有在被讀取時才會清除，現在每次建立新草稿時也會清掉過期的。

## 測試
`StagnationServiceTests`（規則、健康／已完成／次數不足不被標記、主管與員工權限、無資料）、`AnalyticsIntentRulesTests`、`AnalyticsChatHandlerTests`、`SupplementReportLoaderTests`，並補 `ChatAssistantServiceTests` 路由。驗證：`.\mvnw.cmd clean test`，通過後重啟後端。

## 實測句子
- 用 mgr_test：「哪些任務停滯了？」→ 預期 4 項（陳大明、黃雅婷、李哲宇、林小華），陳大明、黃雅婷標示連續卡關
- 用 mgr_test：「陳大明有哪些任務停滯？」→ 只有陳大明
- 用 dev_test（對應林小華）：「哪些任務停滯了？」→ 只有林小華的 1 項
- 用 dev_test：「陳大明有哪些任務停滯？」→ 被擋

## 實測結果
後端測試全過後實測，4 個情境都符合預期：

主管查全部（4 項，陳大明、黃雅婷連續卡關）、主管指定陳大明：

![主管全部](img/step4a-manager-all.png)
![主管指定](img/step4a-manager-one.png)

員工只看到自己的 1 項、查別人被擋（RBAC_DENIED）：

![員工自己](img/step4a-employee-own.png)
![員工被擋](img/step4a-employee-denied.png)

備註：查全部時基準日是 2026-11-28（不是補充資料的 11-27），因為資料庫裡另有一份 11-28 的日報（先前測試時新增的），基準日取「所選同仁最新一份日報」，所以停滯天數多 1 天（19／17／18／18）；指定單一同仁時以該同仁自己的最新日報為準。這是設計行為，不是錯誤。
