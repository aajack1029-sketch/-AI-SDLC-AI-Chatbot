# Step 5h-1：提示詞外部化

## 做了什麼
- 14 個 LLM 提示詞從 Java 程式搬到 `demo/src/main/resources/prompts/*.txt`，由 `PromptLibrary.load("名稱")` 載入（UTF-8、啟動後快取、檔案缺少就明確失敗）。
- **行為完全不變**：搬移前後內容逐字比對，14 個全部相同（用原本的 Java 文字區塊與新檔案比對）。含 `%s` 的檔案仍由程式用 `String.formatted` 代入，和以前一樣。
- 調整措辭現在只需要改文字檔，再重新啟動後端，不用改 Java；也方便組員 review 提示詞的變更（Git diff 只會顯示文字）。

| 檔案 | 用途 |
|---|---|
| `answer-system` / `answer-user` | 問答的系統提示詞與使用者訊息模板（角色、規則、檢索資料） |
| `rag-instructions` | 多來源（權威文件／日報／GitHub）回答指引 |
| `github-filtered-instructions` | GitHub 事件篩選查詢指引 |
| `onboarding-instructions` | 新人導引助理 |
| `general-chat-system` | 一般對話 |
| `handover-tool-guidance` | 交接 Issue 草稿工具規範（5g） |
| `intent-classification` | LLM 意圖分類 |
| `rerank-system` / `rerank-user` | 文件相關性重排 |
| `report-extraction` | 對話新增日報的結構化抽取 |
| `task-extraction-file` / `task-extraction-text` | 日報任務拆解（檔案／自由文字） |
| `handover-advice` | 交接建議 |

## 沒有外部化的
- `@Tool` 的 description（Java 註解必須是編譯期常數，不能讀檔）。
- 回覆給使用者的固定文字（確認卡片、錯誤訊息）：它們不是提示詞，和程式邏輯綁在一起。

## 注意事項
- `%s` 的數量必須和程式端代入的參數數量一致，`PromptLibraryTests` 會檢查每個檔案；提示詞內容裡不要出現單獨的 `%`（要寫 `%%`）。
- 改完提示詞要重新啟動後端才會生效（有快取）。

## 測試
新增 `PromptLibraryTests`（3 項）：每個檔案可載入且 `%s` 數量正確、關鍵規則仍在、缺檔與不安全名稱會明確失敗。既有測試（如檢查系統提示詞含「文件編號」「日報編號」「交接 Issue 草稿工具規範」）不用改，直接證明行為沒變。
驗證：`.\mvnw.cmd clean test`（預期 387 項）。

## 實測結果（2026-12-04）
測試 387 項全過；重啟後端後三種提問都正常，代表打包後的提示詞檔案有被載入：
- 環境文件：「測試機的IP是多少?」→ 192.168.1.105，引用 DOC-ENV-TEST-SERVER-001。
- 日報查詢：「最近有哪些工作日報提到測試？」→ 列出日報並附日報編號。
- 一般對話：「你覺得我是怎麼樣的人?」→ 依角色【MANAGER】回應，不編造內部資料。

![測試 387 項](img/step5h1-1-tests-387.png)
![環境文件](img/step5h1-2-env-doc.png)
![日報查詢](img/step5h1-3-daily-status.png)
![一般對話](img/step5h1-4-general-chat.png)
