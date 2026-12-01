# Step 5f：後台使用者管理（角色管理、建立帳號）

來自組員回覆：要有管理介面，可以管理角色、新增帳號並登入測試。

## 做了什麼
- **後台管理者（ADMIN）登入後多了「🛠️ 後台使用者管理」面板**（原本只顯示「尚未開放」）：
  - **使用者與角色**：列出所有 Firebase 帳號（Email、目前角色、最近登入）。
  - **建立新帳號**：填 Email、初始密碼（至少 8 碼）、角色，員工／主管可同時填「日報作者姓名」（這樣新帳號才看得到自己的日報與交接）。建立後會提示「請用這個帳號登入測試」。
  - **變更角色**：下拉選新角色 → 出現「改為 … ？」→ 按「確定」才生效；對方需要重新登入才會拿到新角色。
  - **我的後台操作紀錄**：自己建立過的帳號、做過的角色變更（只看得到自己的，不是全部人的）。
- **安全規則（後端強制，不只是畫面）**：
  - `/api/v1/admin/**` 只有 ADMIN 角色能呼叫；員工、主管呼叫會是 403。ADMIN 仍然不能使用聊天、日報 API。
  - 不能變更自己的角色（避免把自己鎖在後台外）。
  - 角色只能是 DEVELOPER／MANAGER／ADMIN；Email 格式、密碼長度會檢查；已存在的 Email 回 409。
  - 初始密碼只送給 Firebase，**不會寫進資料庫、日誌或操作紀錄**。
  - 每次建立帳號、變更角色都寫進操作紀錄（類型「建立帳號」「變更角色」，不含密碼）。
- **怎麼連 Firebase**：後端用 Firebase Admin SDK，認證用「後端所在電腦的 gcloud 登入」（Application Default Credentials，和 `scripts/firebase-admin` 的角色設定腳本一樣），不需要也不儲存金鑰檔。**預設關閉**（`app.admin.enabled=false`），沒開啟時後台會顯示「尚未啟用」，不影響其他功能。

## 需要的設定（只有要用後台時）
1. 一個 ADMIN 帳號：Firebase Authentication 建立 `admin_test@example.com`（或沿用現有帳號），用 `scripts\firebase-admin` 的 `npm run set-role` 設成 `ADMIN`（見該資料夾的 README）。
2. 後端所在電腦先登入 gcloud：`gcloud auth application-default login`（帳號需有 Firebase Authentication Admin 權限，疑難排解見 `scripts/firebase-admin/README.md`）。
3. 啟動後端前：PowerShell `$env:APP_ADMIN_ENABLED="true"`。
4. 新增了 Maven 相依套件 `firebase-admin 9.7.0`，第一次建置會下載。

## 目前不做的事
- 不能刪除帳號、停用帳號、重設密碼（可以在 Firebase Console 做）。
- 變更角色不會讓對方「立刻」登出：對方重新登入（或 token 過期約 1 小時）後才會生效。
- 後台操作紀錄只有自己的，管理者看不到員工或主管的操作紀錄（維持「紀錄由本人持有」的決議）。
- 目前 ADMIN 只在這個後台使用；稽核紀錄查詢、Qdrant 管理等後台功能還沒做。

## 測試
`AdminUserServiceTests`（建立帳號並對應作者、密碼不進紀錄、Email／角色正規化、輸入檢查、重複帳號、變更角色、不能改自己、找不到／角色相同、清單排序、只看自己的操作紀錄）、`AdminUserControllerTests`（各種失敗對應的 HTTP 狀態、功能關閉時回 503）、`FirebaseAdminGatewayTests`（關閉時所有操作回「尚未啟用」）。真正連 Firebase 的部分無法在單元測試中驗證，要靠下面的實測。
驗證：`.\mvnw.cmd clean test`（第一次會下載 firebase-admin），通過後**重啟後端**（記得先設 `APP_ADMIN_ENABLED`）、重新整理前端。

## 實測方式
1. 照上面「需要的設定」準備好 ADMIN 帳號、gcloud 登入、環境變數，重啟後端
2. 用 admin_test 登入 → 看到「後台使用者管理」面板與使用者清單（每個人的角色正確）
3. 建立新帳號：例如 `dev5_test@example.com`、密碼自訂、角色員工、作者姓名填一位現有同仁 → 清單出現新帳號
4. **登入測試**：開無痕視窗（或登出），用 dev5_test 登入 → 能進入員工畫面，看得到該作者的日報／提醒
5. 回 admin_test：把 dev5_test 改成「部門主管」→ 按「確定」→ dev5_test 重新登入後變成主管畫面
6. 嘗試把自己（admin_test）改角色 → 沒有選項（顯示「不能變更自己」）
7. 用 dev_test 或 mgr_test 登入 → 看不到後台面板；（選做）用 DevTools 或 curl 呼叫 `/api/v1/admin/users` 應是 403
8. 建立重複 Email → 顯示「這個 Email 已經有帳號了」；密碼少於 8 碼 → 顯示錯誤
9. 面板底部「我的後台操作紀錄」有剛才的建立與變更紀錄（不含密碼）
10. 把 `APP_ADMIN_ENABLED` 拿掉重啟 → 面板顯示「後台管理尚未啟用…」

## 實測結果（全部通過）
- 測試：345 項全過（`img/step5f-1-tests-345.png`）。
- 步驟 2 使用者清單與角色：`img/step5f-2-user-list.png`。
- 步驟 3 建立帳號 `dev5_test`（員工，作者 黃雅婷）：表單 `img/step5f-3-create-form.png`、成功與清單／操作紀錄 `img/step5f-4-created.png`。
- 步驟 4 新帳號登入，看到黃雅婷的提醒與趨勢：`img/step5f-5-new-user-login.png`。
- 步驟 5 改成部門主管（`img/step5f-6-role-changed.png`），重新登入後是主管畫面、看得到全部同仁：`img/step5f-7-manager-view.png`。
- 步驟 6 不能變更自己：`img/step5f-8-cannot-change-self.png`。
- 步驟 7 非 ADMIN 直接呼叫 `/api/v1/admin/users` 回 403（`insufficient_scope`）：`img/step5f-9-non-admin-403.png`。
- 步驟 8 重複 Email 顯示「這個 Email 已經有帳號了」（`img/step5f-10-duplicate-email.png`）；密碼少於 8 碼被擋下（`img/step5f-11-short-password.png`）。
- 步驟 9 操作紀錄有「建立帳號」與「變更角色 DEVELOPER → MANAGER」，不含密碼：`img/step5f-12-audit-log.png`。
- 步驟 10 拿掉 `APP_ADMIN_ENABLED` 後面板顯示「後台管理尚未啟用…」：`img/step5f-13-admin-disabled.png`。

## 附註：改用 REST 呼叫（避免 "Not in GZIP format"）

實測時 Firebase Admin SDK（google-http-client）在部分環境會出現 `Not in GZIP format`，換網路也一樣，但 Node 的 `set-role` 正常。
因此 `FirebaseAdminGateway` 改用 JDK 內建 `HttpClient` 直接呼叫 Identity Toolkit REST API
（`accounts:batchGet / lookup / 建立 / update`），並自行用 `gcloud auth application-default login` 產生的
`application_default_credentials.json` 換取 access token（HTTP/1.1、不要求壓縮）。
對外行為、規則、操作紀錄、前端都不變；認證方式與環境變數設定也和原本相同。
