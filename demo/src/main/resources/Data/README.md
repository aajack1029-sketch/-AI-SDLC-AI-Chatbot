# 資料說明：全部為模擬或測試資料

這個資料夾的所有檔案都是專題展示與開發用的**模擬／測試資料**，不是任何真實企業的資料。

- 人名、專案、日報、任務、公司政策、新人 SOP、Mentor 皆為虛構。
- 信箱都使用 `example.com` 測試信箱；`firebase_uid` 是專題 Firebase 測試帳號的識別碼，不對應真實員工。
- 測試機 IP（例如 `192.168.1.105`）是內網示範位址，不是真實伺服器。
- 日報資料由 AI 產生（`simulated_company_reports.json`，日期範圍 2026-11-03 至 2026-12-09）。
- 評測題庫（`ground_truth_testset.json`、`intent_testset.json`）是團隊自己撰寫的題目，用來測這個系統，不代表任何公開基準。`holdout_testset.json` 是另一個沒參與開發的 AI 依資料出的獨立測試集，說明見 `docs/progress/holdout-testset.md`。
- `mock_daily_reports.json`、`mock_daily_tasks.json` 是舊版／工具用途資料，一般啟動不使用。

簡報與報告引用這些資料時，請一律說明是「模擬資料」。各檔筆數見專案根目錄 `README.md`。
