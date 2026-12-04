# Step 5h-3：調查回答被截斷

## 問題
5h-2 評測（`eval/eval-20261204-145002.json`）發現：83 次由 Gemini 產生的回答中，有 **9 次（約 11%）在句子中間就結束**，例如只回「根據林」「您好」「以下」，或停在「…遇到的問題為」。發生在一般對話與日報查詢，不是特定題目。原因未知，所以先**加診斷、量出原因**，再決定怎麼修；不在不知道原因時亂改。

## 做了什麼
- 新增 `GeminiDiagnosticsAdvisor`：攔截主要的 ChatClient（回答與一般對話）的每次回應，記錄 **結束原因（finishReason）** 與 **token 用量**（輸入、輸出、總數）。
  - 結束原因不是 `STOP`（自然結束）時，用 **WARN** 寫進後端日誌，例如 `Gemini 回應不是自然結束：finishReason=MAX_TOKENS …`。
  - 評測模式（`APP_EVAL_METRICS_ENABLED=true`）下，這些資料也放進 `X-Eval-Metrics`。
- 評測報告新增「Gemini 結束原因與 token」：各結束原因的次數、輸出 token 平均／最大、**思考 token 估算（總數 − 輸入 − 輸出）**，並列出非自然結束的請求。
- 這個攔截器只讀取回應，任何例外都不會影響聊天；一般模式下沒有任何額外輸出（STOP 只寫 debug）。

## 怎麼量（約 4 分鐘）
1. 後端用評測模式啟動（`$env:APP_EVAL_METRICS_ENABLED="true"`），**保持後端視窗開著**，之後要看日誌。
2. 只重跑 5h-2 出現截斷的題目，每題 5 次：
```powershell
node scripts/eval/evaluate.mjs --label gemini-3.5-flash-lite --repeat 5 --only TC-002,TC-007,TC-014,INT-007,INT-010,INT-011,INT-012
```
3. 把新的 `.json` 給我；並把後端視窗中出現 `Gemini 回應不是自然結束` 的幾行貼給我（沒有的話請告訴我「沒有」）。

## 怎麼判讀
| 看到什麼 | 代表 | 對策方向 |
|---|---|---|
| `finishReason=MAX_TOKENS`，輸出 token 很少、思考 token 很多 | 模型的「思考」佔掉輸出額度，回答被擠掉 | 調整輸出上限或關閉／限制思考 |
| `finishReason=STOP`，但回答仍在句子中間斷掉 | 模型自己提早停（flash-lite 類模型偶發） | 偵測到過短／斷尾就重試一次，或換模型 |
| `SAFETY`／`RECITATION` 等 | 被內容過濾 | 檢查該題內容與過濾設定 |
| 沒有任何非 STOP，且這次也沒再截斷 | 偶發，原因可能在服務端 | 加偵測＋重試作為保護，持續觀察 |

## 測試
`GeminiDiagnosticsAdvisorTests`（5 項）、`RequestMetricsTests` 新增 1 項、評測腳本新增 1 項（共 13 項）。
`.\mvnw.cmd clean test` 預期 **399 項**；`node --test scripts/eval/evaluate.test.mjs` 預期 13 項全過。
