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
4. 原本題庫的檢索精確率／召回率在 12/16 已是 100%/100%（`step8-retrieval-quality.md`），改善空間很小，所以另外做了下面的困難題集。
5. 開啟後每次檢索取回的文件數較多，向量檢索耗時可能略增。
6. 沒有採用 Reranking 模型（cross-encoder）：現有的 `app.rerank.mode`（LLM 重排）維持不變，兩者可以並用。

## 困難題集（hybrid-hard，10 題）
現有 26 題在 12/16 已是 100%，看不出差異，所以另外做了 10 題「向量檢索容易弄錯、但字面一定要吻合」的題目：`demo/src/main/resources/Data/hybrid_hard_testset.json`（格式與標準答案題庫相同，題號 HC-001～010）。

| 類型 | 題號 | 例子 | 為什麼對純向量不利 |
|---|---|---|---|
| 日報編號精確查詢 | HC-001～003 | 「REP-SC-20261209-05 這份日報的任務卡在哪裡？」 | 編號是一串數字，語意向量幾乎看不出差別 |
| 卡關原因關鍵字 | HC-004 | 「哪些日報的卡關原因是『等待安全審查資料』？」（3 份） | 其他日報的卡關原因很像（「等待外部審查確認」） |
| 任務名稱＋進度數字 | HC-005～010 | 「『建立評測資料集與回歸腳本』做到 100% 是哪一份日報？」 | 同一任務有 8～26 份日報，只有進度數字不同 |

- 每題的預期來源都用資料逐一核對（任務名稱＋進度、卡關原因或編號），答案唯一或在 3 份以內；測試會檢查預期編號確實存在於日報資料。
- 題目都**不含日期**：有日期的問句會走「日期精確篩選」，不經過混合檢索。
- **偏差提醒：** 這批題目是我看過資料後，針對關鍵字型問題設計的，天然對混合檢索有利。它只能回答「在字面型問題上有沒有幫助」，**不能**代表一般問題的表現；一般問題仍看原本 26 題（不應變差）。
- 只涵蓋日報；權威文件目前只有 1 份、新人 SOP 與公司政策走另一條檢索（`OnboardingKnowledgeService`），都不在混合檢索範圍內。

## 前後對照怎麼做（Gemini）
前提：Gemini 額度已重置（台北 16:00）、兩次評測之間不要改程式與資料、期間不要 `git pull` 或切分支。**每組都要「關閉」「開啟」各跑一次**（困難題沒有舊的基準結果）。

| 組別 | 題目 | 關閉 | 開啟 |
|---|---|---|---|
| 一般題（確認沒變差） | 原本 26 題 | 沿用 `eval-20261216-140030.json`（同程式碼、資料與題庫） | 要跑 |
| 困難題（看有沒有幫助） | HC-001～010 | 要跑 | 要跑 |

1. **關閉**（預設）：
```powershell
$env:APP_EVAL_METRICS_ENABLED="true"
.\mvnw.cmd spring-boot:run
```
另開視窗，在 `demo` 資料夾（帳密環境變數同 `step5h-2-evaluation.md`）：
```powershell
node scripts/eval/evaluate.mjs --suites hybrid-hard --label gemini-hard-off
```
2. 停掉後端，**開啟**：
```powershell
$env:APP_EVAL_METRICS_ENABLED="true"
$env:APP_RETRIEVAL_HYBRID_ENABLED="true"
.\mvnw.cmd spring-boot:run
```
```powershell
node scripts/eval/evaluate.mjs --suites hybrid-hard --label gemini-hard-on
node scripts/eval/evaluate.mjs --suites ground-truth --label gemini-hybrid-on
```
3. 離線算檢索品質（不用額度）：
```powershell
node scripts/eval/retrieval-quality.mjs ..\docs\progress\eval\<hard-off>.json ..\docs\progress\eval\<hard-on>.json --testset src\main\resources\Data\hybrid_hard_testset.json --out ..\docs\progress\eval\retrieval-quality-hybrid-hard.md
node scripts/eval/retrieval-quality.mjs ..\docs\progress\eval\eval-20261216-140030.json ..\docs\progress\eval\<gemini-hybrid-on>.json --out ..\docs\progress\eval\retrieval-quality-hybrid-general.md
```
4. 比較：標準答案通過率、檢索精確率／召回率、延遲 P50／P95、Gemini 呼叫次數。
5. 評測完關掉設定並重啟後端。

## 結果（2026-12-16 晚，Gemini 3.5 Flash Lite，困難題 10 題各跑 1 輪）
| | 混合檢索關閉 | 混合檢索開啟 |
|---|---|---|
| 結果檔 | `eval-20261216-154417` | `eval-20261216-155211` |
| 標準答案通過（引用到預期來源） | 9／10（90%） | 9／10（90%） |
| 檢索精確率／召回率 | 90%／90% | 90%／90% |
| 引用的來源與順序 | — | 與關閉**逐題相同** |
| 回應時間 P50 | 14.6 秒 | 13.8 秒 |
| 向量檢索階段平均耗時 | 290 ms | 281 ms |
| 平均 Gemini 呼叫 | 3.6 | 3.6 |

- 開啟時每題都有執行混合合併（評測記錄到 `hybrid.fuse`），不是開關沒生效。
- **結論：在這批困難題上看不出差異。** 純向量檢索對日報編號、卡關原因與「任務名稱＋進度數字」已經處理得不錯（扣掉 HC-010，其餘 9 題兩邊都是 100%），混合檢索沒有可以改善的空間。
- HC-010 兩邊都失敗，**原因不在檢索**：問句含「IT 支援工單」，被 IT 工單規則攔走，回了工單草稿的說明，沒進到日報檢索。這是和 INT-015 同類型的路由問題（任務名稱撞到規則關鍵字），已修正（PR #79：問句含「日報／進度／完成度／N%」又沒有明確開單語氣時，不當成開工單）；修正後單題重跑（`eval-20261216-160759`，混合檢索關閉）：意圖為 DAILY_STATUS、引用 REP-SC-20261209-01，通過。困難題整體因此是 10／10（HC-010 是修正後只重跑單題，其餘 9 題沿用先前結果，並非 10 題完整重跑）。
- 回應時間的差異不能歸因於混合檢索：開啟那輪的最大值 98.9 秒來自單次 Gemini 重排耗時 78.6 秒（外部延遲，非檢索），且每組只有 10 個樣本、各跑 1 輪。
- **沒有跑原本 26 題的開啟版本**（省 Gemini 額度）：因為困難題都沒有幫助，沒有理由把預設改成開啟，確認「一般題不變差」也就不急。若之後要啟用，再補這一組。

**判定：維持預設關閉。** 程式與開關保留，作為「做過、未見效益」的紀錄；本次實驗的限制（每組 1 輪、題目由我針對關鍵字設計、候選池擴大與 BM25 都只作用在日報）都已列在上面。審查待辦 13 的狀態：已實作並評測，結論是目前資料與題庫下不需要。
