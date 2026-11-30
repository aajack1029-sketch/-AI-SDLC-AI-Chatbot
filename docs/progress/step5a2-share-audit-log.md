# Step 5a-2：操作紀錄改成「員工分享給主管才可看」

來自組員回覆：操作紀錄自己看；主管要在員工有問題、提出要求時，才由 agent 傳給主管看。（保留 45 天與清理 agent 在 5a-3。）

## 改了什麼
- **預設只有本人看得到**：員工只看自己的；**主管不再預設看全部**，只看到「自己的」加上「員工主動分享、且尚未到期」的紀錄。
- **員工要求 agent 分享**：在聊天說「把我的操作紀錄分享給主管」→ 出現確認卡片（申請人／分享對象／內容／有效期間）→ 按「✅ 確認分享」才開放（預設 7 天，`app.audit.share-days` 可調 1～30）；按「✖ 取消」就不會分享。
- **隨時收回**：聊天說「取消分享操作紀錄」，或在「🧾 操作紀錄」面板按「取消分享」，主管立刻看不到。收回不需要再確認（因為只會讓主管看到的範圍變小）。
- **分享本身也有稽核紀錄**：提出、確認、取消、逾時、收回都會留一筆（類型「分享操作紀錄」）。
- 主管說「分享操作紀錄」→ 回覆主管不需要分享。分享卡片 10 分鐘內有效；同時有 IT 工單草稿時，單純的「取消」優先給 IT 工單（避免一句取消兩件事）。
- **API**：`GET /api/v1/actions`（依上述範圍）、`GET /api/v1/actions/share`（自己的分享狀態）、`POST /api/v1/actions/share/revoke`（員工收回）。新資料表 `agent_action_log_shares`（`schema.sql` 自動建立）。
- 面板：員工分享中時顯示「已分享給主管，到 … 為止」與「取消分享」按鈕；主管的面板說明改成「你自己的，加上員工主動分享給你的」。

## 目前不做的事
- 只能分享「整份自己的操作紀錄」，不能挑單筆；分享期間之後新增的紀錄也會一起被看到，直到到期或收回。
- 保留 45 天與清理 agent → 5a-3。

## 測試
`ActionLogRepositoryTests`（員工只看自己、主管只看到自己＋分享中的員工、到期後看不到、收回後看不到、重新分享會取代舊期限、員工收回有稽核且主管不可收回）、`ActionShareRulesTests`（句型）、`ActionShareHandlerTests`（先出卡片不分享、確認後分享 7 天並稽核、取消、逾時、沒有卡片亂確認無效、收回、主管、他人不能代確認）、`ChatAssistantServiceTests`（分享句型與確認走專屬流程、單純「取消」優先給 IT 草稿）。前端 `tsc`／`eslint`／`build` 已通過。
驗證：`.\mvnw.cmd clean test`，通過後**重啟後端**、重新整理前端。

## 實測句子
1. dev_test：先做一筆 IT 工單（開→確認），「🧾 操作紀錄」有一筆；用 mgr_test 看「🧾 操作紀錄」→ **看不到** dev_test 的紀錄（只有主管自己的）
2. dev_test：聊天「把我的操作紀錄分享給主管」→ 出現分享卡片；按「✖ 取消」→ 沒有分享，mgr_test 仍看不到
3. 再說一次，按「✅ 確認分享」→ 面板顯示「已分享給主管，到 … 為止」；mgr_test 重新整理 → 看得到 dev_test 的紀錄（含操作人）
4. dev_test 按面板「取消分享」（或聊天「取消分享操作紀錄」）→ mgr_test 重新整理又看不到
5. mgr_test：聊天「把我的操作紀錄分享給主管」→ 回覆主管不需要分享

## 實測結果
1. dev_test 做一筆 IT 工單（IT-0003），自己的「🧾 操作紀錄」看得到；面板說明為「只有你看得到」：

   ![員工自己的紀錄](img/step5a2-employee-own-log.png)

2. 此時 mgr_test 的「操作紀錄」是空的（看不到 dev_test 的）：

   ![分享前主管看不到](img/step5a2-manager-before-share.png)

3. dev_test 聊天「把我的操作紀錄分享給主管」→ 分享確認卡片；按「取消」→ 沒有分享：

   ![分享卡片](img/step5a2-share-card.png)
   ![取消分享卡片](img/step5a2-share-cancel.png)

4. 取消後 mgr_test 仍然看不到：

   ![取消後主管仍看不到](img/step5a2-manager-after-cancel.png)

5. 再說一次並「確認分享」→ 分享 7 天：

   ![確認分享](img/step5a2-share-confirmed.png)

6. mgr_test 重新整理 → 看得到 dev_test 的紀錄（含操作人，包含分享本身的紀錄：已執行／已取消）：

   ![分享後主管看得到](img/step5a2-manager-sees-shared.png)

7. dev_test 取消分享後，mgr_test 重新整理 → 又看不到了：

   ![收回後主管看不到](img/step5a2-manager-after-revoke.png)

8. mgr_test 在聊天說「分享操作紀錄」→ 回覆主管不需要分享：

   ![主管不需要分享](img/step5a2-manager-no-need.png)
