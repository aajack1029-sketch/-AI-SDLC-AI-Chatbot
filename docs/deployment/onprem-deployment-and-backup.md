# 地端部署與資料備份規劃

> **狀態：規劃（審查待辦第 15 項）。** 本文件、`infra/onprem/` 的範本與腳本都**尚未在正式主機驗證**，也沒有實際部署過。第 8 節列出還沒決定與還沒驗證的事。
> 外部服務如何換成地端，見 [production-replacement.md](production-replacement.md)；本文件補的是「怎麼部署」與「怎麼備份、還原」。

## 1. 範圍
- 目標：正式上線時資料不離開公司網路，LLM、向量庫、資料庫、身分驗證都在內網。
- 展示與測試階段仍可連外網（團隊 2026-12-02 決議），不受本文件影響。

## 2. 部署架構

```mermaid
flowchart LR
    U["使用者瀏覽器"] -- "HTTPS" --> P["反向代理<br/>(憑證與網域待定)"]
    P --> F["前端靜態檔<br/>(npm run build 的 dist)"]
    P --> B["後端 Spring Boot<br/>8080"]
    B --> Q[("Qdrant<br/>6 個 collection")]
    B --> O["Ollama<br/>qwen2.5:7b + bge-m3"]
    B --> D[("SQL 資料庫<br/>目前 H2 檔案<br/>正式改 PostgreSQL")]
    B -. "驗證 JWT" .-> I["公司 SSO / Keycloak<br/>(取代 Firebase)"]
    K["備份腳本<br/>infra/onprem/backup.ps1"] -.-> Q
    K -.-> D
```

## 3. 元件與資源（要實測才能定案）
| 元件 | 目前做法 | 正式上線的注意事項 |
|---|---|---|
| 後端 | `demo/Dockerfile`（Java 17） | 設定一律用環境變數；機密不進 Git、不進映像檔 |
| 前端 | `my-ai-ui` 以 Vite 建置 | 用內網網頁伺服器提供 `dist/`，API 位址與 CORS 對應 |
| Qdrant | 容器，資料在 volume | 固定版本；只開給內網；6 個 collection 的名稱依模型而分開 |
| Ollama | 容器或原生安裝 | **我們在開發機量到的回應：CPU 約 40～80 秒；GPU 曾因 CUDA 當機沒解決**。正式上線需要可用的 GPU 主機或更小的模型，**硬體規格待實測決定**（見 `docs/progress/step6-ollama-latency.md`） |
| SQL | H2 檔案 | 正式環境換 PostgreSQL 或 MariaDB，並在目標資料庫完整跑一次 `schema.sql` |
| 身分驗證 | Firebase | 換公司 SSO；只要簽出相同語意的 JWT（`roles`、email）即可 |

## 4. 部署步驟（範本）
範本在 `infra/onprem/docker-compose.yml`，內含 Qdrant、Ollama、後端；前端與反向代理請依公司環境另外安裝。

1. 複製 `infra/onprem/.env.example` 為 `.env`，填入 JWT 與 CORS 設定（`.env` 已被 gitignore）。
2. `docker compose --env-file .env up -d --build`
3. 下載模型：`docker compose exec ollama ollama pull qwen2.5:7b`，再 pull `bge-m3`。
4. 後端第一次啟動會把模擬資料匯入 Qdrant；之後啟動會略過已索引的資料（避免重複嵌入）。
5. 冒煙測試：登入、問一題日報、問一題新人導引、建立 IT 工單草稿並取消。
6. 驗證模型品質：用 `demo/scripts/eval/evaluate.mjs` 跑完整評測，**地端模型的分數要單獨呈報**，不能沿用 Gemini 的結果。

## 5. 備份策略（提案，需團隊決定）
| 項目 | 要不要備份 | 方式 | 說明 |
|---|---|---|---|
| Qdrant 6 個 collection | 要 | `backup.ps1` 對每個 collection 做 snapshot 並下載 | 也可從來源資料重建，但要重新嵌入，耗時且在雲端模式會用到額度；snapshot 還原較快 |
| SQL 資料庫 | 要 | H2：複製 `daily_reports*` 檔；PostgreSQL：`pg_dump` | H2 複製時後端若正在寫入，檔案可能不一致，需離峰或先停後端 |
| 設定與 `.env` | 要，另存 | 存放在受控的機密位置 | 不放進一般備份資料夾，也不進 Git |
| Ollama 模型 | 不用 | 重新 `ollama pull` | 檔案大且可重新取得 |
| 程式碼與模擬資料 | 不用另外備 | Git | 已在 GitHub |

**建議排程（提案）**：每天 03:00 完整備份；保留最近 14 份；每週一份複製到另一台主機或另一個位置。Windows 可用工作排程器：

```powershell
schtasks /Create /SC DAILY /ST 03:00 /TN "ChatbotBackup" /TR "powershell -NoProfile -File D:\path\to\infra\onprem\backup.ps1 -OutDir D:\backups\chatbot"
```

目標值（**提案、尚未演練驗證**）：最多遺失 24 小時資料（RPO）；還原後 2 小時內恢復服務（RTO）。

**備份保留要和資料保留政策一致**：操作稽核紀錄保留 45 天、經主管確認才清理。舊備份仍含已被清理的紀錄，所以備份保留期（14 份、約 14 天）不要比稽核保留期更長；若要長期保存備份，需另行確認用途與存取權限。

備份內容含日報等資料，備份資料夾要限制存取權限，不要放進 Git，也不要放在其他人可讀的共用位置。

## 6. 還原演練（正式上線前必做）
1. 在測試環境啟動空的 Qdrant 與後端（先停止後端再還原 H2）。
2. `.\restore.ps1 -BackupDir .\backups\<時間戳記> -RestoreH2`
3. 腳本會比對雜湊與每個 collection 的筆數（manifest 內有備份時的筆數）；有任何不符會回傳錯誤。
4. 啟動後端，檢查：日報 collection 的筆數與備份時相同（模擬資料為 162 筆）、登入與一題日報查詢正常。
5. 記錄花費時間，作為 RTO 的實測值，並填入第 7 節。

## 7. 驗證紀錄
| 項目 | 結果 | 日期 | 執行者 |
|---|---|---|---|
| `backup.ps1` 在開發機執行 | 尚未執行 | | |
| `restore.ps1` 還原演練 | 尚未執行 | | |
| `docker compose` 完整啟動 | 尚未執行 | | |
| 地端模型完整評測 | 尚未執行（Ollama 開發機 CPU 結果見 `docs/progress/step7-gemini-vs-ollama.md`） | | |

## 8. 還沒決定、還沒驗證的事
- [ ] 地端主機的硬體（是否有 GPU）、作業系統、誰維運。
- [ ] 內網網域與 HTTPS 憑證。
- [ ] 正式資料庫選哪一種（PostgreSQL 或 MariaDB）。
- [ ] 公司 SSO 的類型與 `roles` claim 對應。
- [ ] 備份存放位置（另一台主機、NAS 或其他）、誰有權限讀。
- [ ] 範本與腳本實機驗證（第 7 節）。
- [ ] 工單與交接 Issue 要改接 GitLab 或 Jira（見 production-replacement.md）。
