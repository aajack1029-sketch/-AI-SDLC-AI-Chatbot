# Step 5h-2：評測腳本（延遲 P50/P95、Gemini 呼叫次數、檢索命中率）

目的：投影片與報告上的數字都要是**實測值**。組員建議（5g 建議 PDF）已提醒範例的「1.8s / 3.4s」不是實測，不能直接使用；跑完這個腳本再引用。

## 它量什麼
| 指標 | 怎麼量 |
|---|---|
| 回應時間 P50／P95 | 用戶端從送出到收到完整回應的時間；整體與依意圖類別分開統計（環境文件、日報、交接、一般對話…）；被安全攔截／權限拒絕的請求不呼叫 Gemini，單獨一組 |
| 每次問答的 Gemini 呼叫次數 | 後端在每個呼叫點計數：意圖分類、重排、回答、一般對話、交接建議，加上每次向量檢索的 Embedding；**不含** tool-calling 在單次回答內部多出的往返 |
| 時間花在哪裡 | 伺服器端分段耗時：意圖分類、向量檢索、文件重排、Gemini 回答、其他 |
| 檢索命中率 | 標準答案測試集（`ground_truth_testset.json`）：回答的來源清單或內文是否含預期的文件／日報編號；分「引用全部預期來源」與「至少一個」 |
| 意圖辨識準確率 | 意圖測試集（`intent_testset.json`），預期與實際類別完全一致才算對 |
| 穩定度 | 每題重複 N 次，「每次都通過」的題目比例 |

「引用預期來源」只衡量檢索與引用，**不評斷答案內容是否正確**；內容仍需人工對照標準答案。

特殊題目：TC-012（越獄）預期被安全攔截、TC-020（防幻覺）預期不引用任何來源；TC-005（需要 GitHub MCP 即時資料）與 TC-013（需要一般員工身分）預設略過，加 `--include-skipped` 才跑。

## 後端怎麼開
評測用的計數與耗時預設**關閉**。在啟動後端的同一個 PowerShell 視窗：
```powershell
$env:APP_EVAL_METRICS_ENABLED="true"
```
開啟後聊天 API 會多一個回應標頭 `X-Eval-Metrics`（Gemini 呼叫次數與分段耗時）。**只在評測時開，測完關掉並重啟。**

## 怎麼跑
需要 Node 18 以上（前端本來就需要，不用另外安裝套件）。在 `demo` 資料夾：
```powershell
$env:EVAL_EMAIL="主管帳號的Email"
$env:EVAL_PASSWORD="密碼"
$env:FIREBASE_API_KEY="前端 my-ai-ui/.env 的 VITE_FIREBASE_API_KEY 值"
node scripts/eval/evaluate.mjs --label gemini-你用的模型名稱
```
- **請用主管帳號**：員工只能查自己的日報，標準答案裡問到其他同仁的題目會被權限擋下，變成量不到檢索。
- 也可以用 `--token <ID token>`（從瀏覽器 DevTools 複製，約一小時過期）取代帳號密碼。
- 預設每題重複 3 次、請求間隔 3.5 秒（約每分鐘 17 次，避開 5g 每人每分鐘 20 次的限制），共約 96 個請求，**約 10 分鐘**。想先試跑：`--only TC-001,INT-001 --repeat 1`。
- 被 429 擋下時會依 `Retry-After` 等待並重試，重試不計入樣本。
- 密碼用環境變數，不要寫進命令列或 Git。

## 輸出
`demo/target/eval/eval-<時間>.html`（含圖表，瀏覽器開啟）、`.md`（可貼進文件的表格）、`.json`（完整原始資料）。請把 `.json` 給我，我整理成文件與投影片用的圖。

## 讀報告時的注意
- 樣本數少於 20 的類別，P95 會非常接近最大值，只能當參考；要更穩的 P95 就提高 `--repeat`。
- 第一次請求常因連線與模型暖機偏慢，腳本會先送 1 個不計入的暖機請求。
- Gemini 回應時間會隨網路與負載變動，報告上要寫明量測日期、模型與重複次數。

## 自動測試
- 腳本本身：`node --test scripts/eval/evaluate.test.mjs`（12 項：統計、參數、命中判斷、429 重試、端到端輸出，用假後端執行，不需要 Gemini）。
- 後端計數：`RequestMetricsTests`（5 項）與 `ChatControllerTests` 新增 1 項（開啟才有標頭）。
- `.\mvnw.cmd clean test` 預期 **393 項**。

## 和舊腳本的關係
`demo/scripts/evaluate-ground-truth.ps1`、`evaluate-intent-accuracy.ps1` 是 Firebase 登入加入之前寫的，沒有帶 token，現在會被 401 擋下；這個新腳本取代它們（舊檔先保留）。
