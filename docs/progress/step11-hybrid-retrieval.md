# Step 11：混合檢索（Hybrid Search）— 審查待辦 13

## 做了什麼
- 新增 `HybridRanker`：把「向量相似度排名」和「關鍵字 BM25 排名」用 RRF（Reciprocal Rank Fusion，k=60）合併。
  - 關鍵字切詞：英數字詞（含 IP、版本號）小寫保留；中文用相鄰兩字（bigram）。
  - 關鍵字分數只在向量檢索取回的**候選池**內計算，沒有另建全文索引。
- `ChatAssistantService.hybridSearch`：開啟時，先把向量檢索的 topK 放大成候選池（預設 20），再用 RRF 截回原本的份數（權威文件 3、日報 8）。
- 套用範圍：**權威知識文件**與**同仁日報**。GitHub 事件不動；已用「日期」精確篩選的日報（相似度門檻為 0）不動。
- 權限過濾條件隨檢索請求一起送出，混合檢索不會放寬任何角色權限（有測試）。

## 開關（預設關閉）
| 設定 | 預設 | 說明 |
|---|---|---|
| `app.retrieval.hybrid.enabled` | `false` | 環境變數 `APP_RETRIEVAL_HYBRID_ENABLED=true` 開啟 |
| `app.retrieval.hybrid.pool-size` | `20` | 候選池大小，環境變數 `APP_RETRIEVAL_HYBRID_POOL_SIZE` |

預設關閉的原因：還沒用評測證明開啟比較好。**未經前後對照，不要宣稱混合檢索提升了效果。**

## 限制（誠實說明）
1. 這是「擴大候選池後重排」，不是獨立的第二條檢索管道：向量檢索（含相似度門檻）沒撈進來的文件，關鍵字再吻合也不會出現。
2. BM25 的詞頻統計只看候選池（最多 20 份），idf 不穩定；資料量小時差異可能不明顯。
3. 中文 bigram 沒有斷詞與同義詞處理。
4. 目前題庫的檢索精確率／召回率在 12/16 已是 100%/100%（`step8-retrieval-quality.md`），**改善空間很小**，這組題目可能看不出差異；若要證明效益，需要補一批「專有名詞／編號」型的困難題。
5. 開啟後每次檢索取回的文件數較多，向量檢索耗時可能略增。
6. 沒有採用 Reranking 模型（cross-encoder）：現有的 `app.rerank.mode`（LLM 重排）維持不變，兩者可以並用。

## 前後對照怎麼做（Gemini，用同一批 26 題）
前提：Gemini 額度已重置、兩次評測之間不要改程式與資料。

1. **基準（關閉）**：沿用 `docs/progress/eval/eval-20261216-140030.json`（同一份程式碼、資料與題庫）。若想要更嚴謹，在同一天再跑一次關閉狀態。
2. **開啟**：在啟動後端的同一個 PowerShell 視窗：
```powershell
$env:APP_EVAL_METRICS_ENABLED="true"
$env:APP_RETRIEVAL_HYBRID_ENABLED="true"
.\mvnw.cmd spring-boot:run
```
3. 另開視窗，在 `demo` 資料夾（帳密環境變數同 `step5h-2-evaluation.md`）：
```powershell
node scripts/eval/evaluate.mjs --label gemini-hybrid-on
```
4. 離線算檢索品質（不用額度）：
```powershell
node scripts/eval/retrieval-quality.mjs ..\docs\progress\eval\eval-20261216-140030.json ..\docs\progress\eval\<新結果>.json --out ..\docs\progress\eval\retrieval-quality-hybrid.md
```
5. 比較：標準答案通過率、意圖準確率、檢索精確率／召回率、延遲 P50／P95、Gemini 呼叫次數。
6. 評測完關掉設定並重啟後端。

## 結果
**尚未實測。** 跑完之後把數字與結論補在這一節；若沒有明顯差異，就如實寫「在目前題庫看不出差異」並維持預設關閉。
