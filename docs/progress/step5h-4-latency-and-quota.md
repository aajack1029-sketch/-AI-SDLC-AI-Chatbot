# Step 5h-4：降低 Gemini 呼叫次數與評測限速

## 為什麼先做這個

2026-12-05 凌晨評測遇到大量 503，後端日誌是 Gemini 429：免費額度**每天 500 次、每分鐘 15 次**
（`gemini-3.5-flash-lite`，用量頁顯示 505/500、RPM 17/15）。

- 一題 RAG 約 4 次 Gemini 呼叫、一般對話 2 次，免費額度每天只夠問約 125 題。
- 第一輪評測（96 題）的請求間隔約 12 秒、每題約 3.6 次呼叫，等於每分鐘約 18 次，**超過每分鐘 15 次**。
  Spring AI 遇到 429 會自動退避重試，這很可能是分類平均 4.5 秒（最慢 20 秒）、重排序最慢 47 秒的原因之一。
  也就是 5h-2 的延遲數字可能偏高，之後的前後對照必須在不超過每分鐘上限的條件下量。

## 本次改動

| 項目 | 說明 |
|---|---|
| 評測限速 `--max-gemini-rpm` | 預設 12。每個請求結束後，依它實際用掉的 Gemini 呼叫數補足等待時間，避免超過每分鐘上限；`0` 表示不限速。 |
| 重排序開關 `app.rerank.mode` | `llm`（預設，行為不變）或 `score`（直接取向量相似度前 3 筆，不呼叫 Gemini，RAG 每題少 1 次）。環境變數 `APP_RERANK_MODE`。 |

預設值都不改變現有行為。`score` 模式會不會讓答對率下降，要用評測腳本實測後才決定要不要當預設。

## 如何比較

額度恢復後，各跑一次同樣的題目（建議 `--repeat 3`，限速預設 12 即可）：

```powershell
# A：現狀 (llm 重排序)
node scripts/eval/evaluate.mjs --label rerank-llm --repeat 3 --only TC-002,TC-007,TC-010,TC-014,INT-007

# B：重啟後端時加上 $env:APP_RERANK_MODE="score"
node scripts/eval/evaluate.mjs --label rerank-score --repeat 3 --only TC-002,TC-007,TC-010,TC-014,INT-007
```

看三件事：Gemini 呼叫數（預期 4 → 3）、P50/P95、`hit_all`（答對率是否掉）。
