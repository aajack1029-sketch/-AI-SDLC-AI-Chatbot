-- 日報結構化統計表（語意內容仍存放於 Qdrant；這裡只放可做 SQL 統計的欄位）
CREATE TABLE IF NOT EXISTS daily_reports (
    report_id   VARCHAR(100)  PRIMARY KEY,
    report_date DATE          NOT NULL,
    author      VARCHAR(100)  NOT NULL,
    author_uid  VARCHAR(128),
    role_title  VARCHAR(100),
    project     VARCHAR(200), -- 委託表的 project_id 使用此欄位的既有專案值
    role_access VARCHAR(20)   NOT NULL
);
ALTER TABLE daily_reports ADD COLUMN IF NOT EXISTS author_uid VARCHAR(128);

CREATE TABLE IF NOT EXISTS report_tasks (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    report_id        VARCHAR(100)  NOT NULL,
    task_name        VARCHAR(500)  NOT NULL,
    progress_percent INT           NOT NULL,
    priority         VARCHAR(10)   NOT NULL,
    is_blocked       BOOLEAN       NOT NULL DEFAULT FALSE,
    blocker_note     VARCHAR(1000),
    -- progress_percent (0-100) 與 priority (HIGH/MEDIUM/LOW) 由 Java 端
    -- StructuredTask / TaskPriority 驗證；H2 的 CHECK 限制在此環境執行時出錯 (23514)，暫不使用。
    CONSTRAINT fk_report_tasks_report FOREIGN KEY (report_id)
        REFERENCES daily_reports (report_id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_daily_reports_author_date ON daily_reports (author, report_date);
CREATE INDEX IF NOT EXISTS idx_daily_reports_author_project_date
    ON daily_reports (author, project, report_date);
CREATE INDEX IF NOT EXISTS idx_daily_reports_author_uid_date
    ON daily_reports (author_uid, report_date);
CREATE INDEX IF NOT EXISTS idx_report_tasks_report ON report_tasks (report_id);

-- 登入帳號 (Firebase email) 與日報作者姓名的對應；員工只能看自己的交接摘要，需靠此表判斷。
CREATE TABLE IF NOT EXISTS user_authors (
    email       VARCHAR(200) PRIMARY KEY,
    author      VARCHAR(100) NOT NULL,
    firebase_uid VARCHAR(128)
);
ALTER TABLE user_authors ADD COLUMN IF NOT EXISTS firebase_uid VARCHAR(128);
CREATE UNIQUE INDEX IF NOT EXISTS idx_user_authors_firebase_uid ON user_authors (firebase_uid);

-- 新人導引 (Step 3b)：每位新人的到職日與 Mentor，以及已完成的導引步驟。
CREATE TABLE IF NOT EXISTS onboarding_profiles (
    email       VARCHAR(200) PRIMARY KEY,
    start_date  DATE         NOT NULL,
    mentor      VARCHAR(200),
    firebase_uid VARCHAR(128),
    author      VARCHAR(100)
);
ALTER TABLE onboarding_profiles ADD COLUMN IF NOT EXISTS firebase_uid VARCHAR(128);
ALTER TABLE onboarding_profiles ADD COLUMN IF NOT EXISTS author VARCHAR(100);

CREATE TABLE IF NOT EXISTS onboarding_step_progress (
    email        VARCHAR(200) NOT NULL,
    step_id      INT          NOT NULL,
    completed_at TIMESTAMP    NOT NULL,
    PRIMARY KEY (email, step_id)
);

-- IT 支援工單 (Step 3c)：必須由使用者明確確認後才會寫入。
CREATE TABLE IF NOT EXISTS it_support_tickets (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    requester_email VARCHAR(200)  NOT NULL,
    category        VARCHAR(40)   NOT NULL,
    summary         VARCHAR(500)  NOT NULL,
    status          VARCHAR(20)   NOT NULL,
    created_at      TIMESTAMP     NOT NULL
);
-- Step 5e：同步到 GitHub 後記下對應 Issue 的網址 (沒有同步則為空)；舊資料庫也能升級。
ALTER TABLE it_support_tickets ADD COLUMN IF NOT EXISTS github_issue_url VARCHAR(300);

-- 停滯提醒 (Step 4c)：排程偵測到的停滯任務。OPEN → ACKNOWLEDGED (使用者已看過) → RESOLVED (後來不再停滯)。
CREATE TABLE IF NOT EXISTS analytics_alerts (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    author        VARCHAR(100)  NOT NULL,
    task_name     VARCHAR(500)  NOT NULL,
    message       VARCHAR(1500) NOT NULL,
    stagnant_days INT           NOT NULL,
    as_of         DATE          NOT NULL,
    status        VARCHAR(20)   NOT NULL,
    created_at    TIMESTAMP     NOT NULL,
    updated_at    TIMESTAMP     NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_analytics_alerts_author_status ON analytics_alerts (author, status);

-- 代理人操作稽核紀錄 (Step 4d)：操作與受控資料查閱都留存執行者、時間、類型及結果。
-- PROPOSED (已提出、等待確認) → EXECUTED (確認並已執行) / CANCELLED (使用者取消或被新草稿取代) / EXPIRED (逾時) / FAILED (執行失敗)。
CREATE TABLE IF NOT EXISTS agent_action_logs (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    actor_email  VARCHAR(200)  NOT NULL,
    actor_role   VARCHAR(20)   NOT NULL,
    action_type  VARCHAR(50)   NOT NULL,
    summary      VARCHAR(600)  NOT NULL,
    status       VARCHAR(20)   NOT NULL,
    result_ref   VARCHAR(200),
    created_at   TIMESTAMP     NOT NULL,
    updated_at   TIMESTAMP     NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_agent_action_logs_actor ON agent_action_logs (actor_email, id);

-- 操作紀錄的分享 (Step 5a-2)：員工主動要求 agent 分享後，主管才看得到該員工的操作紀錄；到期或取消即失效。
CREATE TABLE IF NOT EXISTS agent_action_log_shares (
    actor_email VARCHAR(200) PRIMARY KEY,
    shared_at   TIMESTAMP    NOT NULL,
    expires_at  TIMESTAMP    NOT NULL
);

-- 正式代理委託：授權限定於委託人、代理人、專案及有效日期區間。
-- status: PENDING / APPROVED / REVOKED；只有 APPROVED 且在有效日期內的紀錄可授權存取。
CREATE TABLE IF NOT EXISTS handover_delegations (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    delegator_author VARCHAR(100) NOT NULL,
    delegate_uid     VARCHAR(128) NOT NULL,
    project_id       VARCHAR(64)  NOT NULL,
    start_date       DATE         NOT NULL,
    end_date         DATE         NOT NULL,
    status           VARCHAR(20)  NOT NULL DEFAULT 'APPROVED',
    created_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_handover_delegations_delegate_scope
    ON handover_delegations (delegate_uid, project_id, status, start_date, end_date);
CREATE INDEX IF NOT EXISTS idx_handover_delegations_delegator_scope
    ON handover_delegations (delegator_author, project_id);

-- 操作紀錄清理請求 (Step 5a-3)：排程找出超過保留期限的紀錄，先建立 PENDING 請求，主管確認 (APPROVED) 才刪除；
-- 主管選擇略過則為 REJECTED。刪除只針對請求當時看到的截止時間之前的紀錄。
CREATE TABLE IF NOT EXISTS audit_cleanup_requests (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    cutoff_at     TIMESTAMP    NOT NULL,
    record_count  INT          NOT NULL,
    status        VARCHAR(20)  NOT NULL,
    created_at    TIMESTAMP    NOT NULL,
    decided_at    TIMESTAMP,
    decided_by    VARCHAR(200),
    deleted_count INT          NOT NULL DEFAULT 0
);

-- 新人到職日提案 (Step 5c)：agent 在新人第一次使用導引時依首次使用日提議到職日，主管核准／駁回。
-- status: PENDING / APPROVED / REJECTED；final_date 是核准時實際採用的日期 (主管可能調整過)。
CREATE TABLE IF NOT EXISTS onboarding_start_proposals (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    email         VARCHAR(200) NOT NULL,
    proposed_date DATE         NOT NULL,
    status        VARCHAR(20)  NOT NULL,
    proposed_at   TIMESTAMP    NOT NULL,
    decided_by    VARCHAR(200),
    decided_at    TIMESTAMP,
    final_date    DATE
);

CREATE INDEX IF NOT EXISTS idx_start_proposals_email ON onboarding_start_proposals (email);
