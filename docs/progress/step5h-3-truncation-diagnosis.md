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

## 實測結果 2026-12-04（診斷版，7 題 × 5 次）

資料：`eval/eval-20261204-152550.json`。

| 項目 | 結果 |
|---|---|
| 有觀測到的請求 | 34 |
| 結束原因 | **STOP 34 / 34**（沒有 MAX_TOKENS、SAFETY） |
| 思考 token（估算） | 0 |
| 輸出 token | 平均 201、最大 406 |

被截斷的 5 筆（TC-002#2、TC-007#2、INT-007#5、INT-010#4、INT-012#4），Gemini 都是正常 STOP，
輸出 token 也很正常（例如答案只剩「你好」兩個字，但輸出 token 是 402）。
也就是說**模型有把整段回答寫完，是我們這邊只拿到前面一小段**。

### 原因

Spring AI 的 `ChatClient...call().content()` 只讀 `ChatResponse` 的**第一個 Generation**。
Gemini 會把一次回答拆成多個 part，Spring AI 的 Google GenAI 整合再把每個 part 變成一個 Generation
（同類問題見 spring-ai issue #4522、#4556），所以只讀第一個就變成半句話。這也解釋了：

- 截斷位置毫無規律（3 個字～70 個字都有）。
- 截斷的回答沒有「來源」，`references` 是空的。
- 結束原因是 STOP、token 用量正常。

### 修正

- 新增 `ModelText.join(ChatResponse)`，把所有 Generation 的文字依序接起來。
- 兩處回答（一般對話、RAG 回答）改用 `.call().chatResponse()` + `ModelText.join`。
  重排序與意圖分類的回應很短，維持原樣。
- 診斷 advisor 另外記錄 `generations`（段數）、`chars.first`（第一段字數）、`chars.all`（全部字數）；
  若兩者不同，後端會 WARN「Gemini 回應被拆成 N 段」，可以直接確認這個原因。

驗證方式：修正後重跑同樣 7 題 × 5 次，預期「被截斷」為 0；後端若出現「被拆成 N 段」的 WARN，就是原因確認。

### 其他發現

- INT-012#3 回 HTTP 500（1.9 秒就失敗，沒有 Gemini 指標），需要該時間點的後端錯誤日誌才能判斷。

## 修正後驗證 2026-12-05（5 題 × 3 次，共 15 次）

資料：`eval/eval-20261205-130258.json`（修正已含在 main：PR #33）。

| 項目 | 結果 |
|---|---|
| 請求成功 | 15 / 15 |
| 回答被截斷 | **0**（人工檢查 15 筆都完整） |
| 結束原因 | STOP 15 / 15 |
| 答對率（ground truth） | hit_all 100%（6/6） |
| 意圖準確率 | 100%（9/9） |

### 原因確認

INT-007 第 2 次的診斷記錄：`generations = 2`、`chars.first = 209`、`chars.all = 404`。
Gemini 把這則回答拆成 2 段，第一段只有 209 字；修正前的 `content()` 只會拿到這 209 字，修正後拿到完整的 404 字。
這就是之前「結束原因 STOP、token 正常，但答案只剩半句」的原因。15 次中出現 1 次，與先前觀察到的約 11% 同一個量級。

### 附帶觀察：先前延遲數字偏高

| | 5h-2（96 次，約每分鐘 18 次呼叫） | 本次（15 次，有限速） |
|---|---|---|
| 總延遲 P50 / P95 | 12.1 s / 29.3 s | 6.7 s / 9.4 s |
| 分類平均 | 4.5 s | 2.3 s |
| 重排序平均 | 6.5 s | 1.2 s |

兩次的題目組合與樣本數不同，不能直接當作嚴格的前後比較；但差距主要出現在最慢的那些請求，與
「超過免費額度每分鐘 15 次而被限流、重試退避」的推論一致。之後比較都應在限速下量測（見 5h-4）。

### 其他

- TC-007 第 3 次被分類為 ENVIRONMENT_DOC + DAILY_STATUS（其餘 2 次只有 DAILY_STATUS），多做一次知識庫檢索與 1 次呼叫，答案仍正確。分類偶爾不穩定。
- 先前的 HTTP 500（INT-004、INT-012#3、TC-007#4）本次沒有再出現，原因未明，若再發生需要後端 `ERROR` 日誌。
