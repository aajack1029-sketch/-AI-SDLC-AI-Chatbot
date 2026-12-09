package com.example.demo.report;

import com.example.demo.actions.ActionLogRepository;
import com.example.demo.report.DailyReportSqlRepository.TaskRow;
import com.example.demo.report.HandoverService.SortBy;
import com.example.demo.report.HandoverSummary.HandoverTask;
import com.example.demo.report.HandoverSummary.TaskStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HandoverServiceTests {

    private static TaskRow row(String reportId, String date, String name, int progress,
                               TaskPriority priority, boolean blocked, String note) {
        return new TaskRow(reportId, LocalDate.parse(date), name, progress, priority, blocked, note);
    }

    // ---- 純邏輯：去重、狀態、排序 ----

    @Test
    void sameTaskPlannedThenCompletedIsMergedAndKeepsTheLatestState() {
        HandoverSummary summary = HandoverService.build("林小華",
                LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-10"),
                List.of(
                        row("R1", "2026-10-01", "整理測試報告", 0, TaskPriority.LOW, false, null),
                        row("R2", "2026-10-02", "整理測試報告", 100, TaskPriority.LOW, false, null)),
                SortBy.PRIORITY);

        assertThat(summary.rawTaskCount()).isEqualTo(2);
        assertThat(summary.duplicatesRemoved()).isEqualTo(1);
        assertThat(summary.tasks()).hasSize(1);
        HandoverTask task = summary.tasks().get(0);
        assertThat(task.status()).isEqualTo(TaskStatus.DONE);
        assertThat(task.occurrences()).isEqualTo(2);
        assertThat(task.reportId()).isEqualTo("R2");
    }

    @Test
    void sameWorkWithDifferentStatusVerbOrPrefixIsMerged() {
        assertThat(HandoverService.similar("部署 Qdrant 向量資料庫", "部署Qdrant向量資料庫")).isTrue();
        assertThat(HandoverService.similar("進行 GCP 雲端成本盤點", "完成 GCP 雲端成本盤點")).isTrue();
        assertThat(HandoverService.similar("請假至 A 客戶端做實體環境建置與系統展示", "實體環境建置與系統展示"))
                .isTrue();
    }

    @Test
    void differentTasksWithSimilarWordingAreNotMerged() {
        assertThat(HandoverService.similar("低優先度進行中任務", "中優先度進行中任務")).isFalse();
        assertThat(HandoverService.similar("搭建完成 GitHub MCP Server", "完成 GitHub MCP Server 權限設定"))
                .isFalse();
        assertThat(HandoverService.similar("更新 Prompt Injection 測試", "收集 Prompt Injection 越獄語句"))
                .isFalse();
        assertThat(HandoverService.similar("部署 Qdrant 向量資料庫", "部署 Docker 環境")).isFalse();
        assertThat(HandoverService.similar("修正登入流程", "整理測試報告")).isFalse();
        assertThat(HandoverService.similar("", "任務")).isFalse();
    }

    @Test
    void classifiesTaskStatus() {
        assertThat(HandoverService.statusOf(row("R", "2026-10-01", "a", 100, TaskPriority.LOW, false, null)))
                .isEqualTo(TaskStatus.DONE);
        assertThat(HandoverService.statusOf(row("R", "2026-10-01", "a", 50, TaskPriority.LOW, false, null)))
                .isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(HandoverService.statusOf(row("R", "2026-10-01", "a", 0, TaskPriority.LOW, false, null)))
                .isEqualTo(TaskStatus.NOT_STARTED);
        assertThat(HandoverService.statusOf(row("R", "2026-10-01", "a", 0, TaskPriority.LOW, true, "等待")))
                .isEqualTo(TaskStatus.BLOCKED);
        assertThat(HandoverService.statusOf(row("R", "2026-10-01", "a", 100, TaskPriority.LOW, true, "舊的")))
                .isEqualTo(TaskStatus.DONE);
    }

    @Test
    void openTasksComeFirstThenSortedByPriorityOrProgress() {
        List<TaskRow> rows = List.of(
                row("R1", "2026-10-01", "上線前的資安檢查", 100, TaskPriority.HIGH, false, null),
                row("R1", "2026-10-01", "整理客戶需求文件", 80, TaskPriority.LOW, false, null),
                row("R1", "2026-10-01", "修復付款漏洞", 0, TaskPriority.HIGH, false, null),
                row("R1", "2026-10-01", "開發報表匯出功能", 20, TaskPriority.MEDIUM, false, null));

        HandoverSummary byPriority = HandoverService.build("a", null, null, rows, SortBy.PRIORITY);
        assertThat(byPriority.tasks()).extracting(HandoverTask::taskName).containsExactly(
                "修復付款漏洞", "開發報表匯出功能", "整理客戶需求文件", "上線前的資安檢查");

        HandoverSummary byProgress = HandoverService.build("a", null, null, rows, SortBy.PROGRESS);
        assertThat(byProgress.tasks()).extracting(HandoverTask::taskName).containsExactly(
                "修復付款漏洞", "開發報表匯出功能", "整理客戶需求文件", "上線前的資安檢查");
    }

    @Test
    void statusCountsCoverAllStatuses() {
        HandoverSummary summary = HandoverService.build("a", null, null, List.of(
                row("R", "2026-10-01", "任務甲", 100, TaskPriority.LOW, false, null),
                row("R", "2026-10-01", "任務乙", 40, TaskPriority.LOW, false, null),
                row("R", "2026-10-01", "任務丙", 0, TaskPriority.LOW, true, "等待核准"),
                row("R", "2026-10-01", "任務丁", 0, TaskPriority.LOW, false, null)), SortBy.PRIORITY);

        assertThat(summary.statusCounts()).containsEntry(TaskStatus.DONE, 1)
                .containsEntry(TaskStatus.IN_PROGRESS, 1)
                .containsEntry(TaskStatus.BLOCKED, 1)
                .containsEntry(TaskStatus.NOT_STARTED, 1);
        assertThat(summary.totalTasks()).isEqualTo(4);
    }

    // ---- 搭配 H2：權限與日期預設 ----

    private EmbeddedDatabase database;
    private DailyReportSqlRepository repository;
    private HandoverService service;
    private HandoverDelegationRepository delegationRepository;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new DailyReportSqlRepository(database);
        delegationRepository = new HandoverDelegationRepository(database);
        service = new HandoverService(repository, delegationRepository);
        jdbc = new JdbcTemplate(database);
        repository.save(report("R1", "2026-10-01", "林小華", "DEVELOPER",
                new StructuredTask("建立金流模組", 60, TaskPriority.HIGH, false, null)));
        repository.save(report("R2", "2026-10-20", "林小華", "DEVELOPER",
                new StructuredTask("建立金流模組", 100, TaskPriority.HIGH, false, null),
                new StructuredTask("部署環境", 0, TaskPriority.HIGH, true, "等待權限核准")));
        repository.save(report("R3", "2026-10-21", "林小華", "MANAGER",
                new StructuredTask("主管限定的決策任務", 0, TaskPriority.HIGH, false, null)));
        repository.save(report("R4", "2026-10-20", "陳大明", "DEVELOPER",
                new StructuredTask("重構元件", 30, TaskPriority.MEDIUM, false, null)));
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private static StructuredReport report(String id, String date, String author, String access,
                                           StructuredTask... tasks) {
        return new StructuredReport(id, LocalDate.parse(date), author, null, null, access, List.of(tasks));
    }

    private static StructuredReport report(
            String id, LocalDate date, String author, String project, StructuredTask... tasks) {
        return new StructuredReport(id, date, author, null, project, "DEVELOPER", List.of(tasks));
    }

    @Test
    void developerSeesOwnTasksOnlyFromDeveloperAccessibleReports() {
        HandoverSummary summary = service.summarize("DEVELOPER", "林小華", null, null, null, SortBy.PRIORITY);

        assertThat(summary.author()).isEqualTo("林小華");
        assertThat(summary.tasks()).extracting(HandoverTask::taskName)
                .doesNotContain("主管限定的決策任務")
                .contains("建立金流模組", "部署環境");
        // 預設區間：以作者最新 (可見) 日報 10/20 為終點往前 14 天 → 10/07 起，所以 10/01 那筆不算
        assertThat(summary.to()).isEqualTo(LocalDate.parse("2026-10-20"));
        assertThat(summary.from()).isEqualTo(LocalDate.parse("2026-10-07"));
        assertThat(summary.rawTaskCount()).isEqualTo(2);
    }

    @Test
    void managerCanSeeManagerOnlyReportsAndOtherAuthors() {
        HandoverSummary own = service.summarize("MANAGER", "黃雅婷", "林小華", null, null, SortBy.PRIORITY);
        assertThat(own.tasks()).extracting(HandoverTask::taskName).contains("主管限定的決策任務");

        HandoverSummary other = service.summarize("MANAGER", "黃雅婷", "陳大明", null, null, SortBy.PRIORITY);
        assertThat(other.tasks()).extracting(HandoverTask::taskName).containsExactly("重構元件");
    }

    @Test
    void developerCannotReadAnotherAuthorsSummary() {
        assertThatThrownBy(() ->
                service.summarize("DEVELOPER", "林小華", "陳大明", null, null, SortBy.PRIORITY))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void developerWithoutAuthorMappingIsDenied() {
        assertThatThrownBy(() ->
                service.summarize("DEVELOPER", null, null, null, null, SortBy.PRIORITY))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void managerMustSpecifyAnAuthorWhenHasNoMapping() {
        assertThatThrownBy(() ->
                service.summarize("MANAGER", null, null, null, null, SortBy.PRIORITY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unknownAuthorReturnsEmptySummary() {
        HandoverSummary summary = service.summarize("MANAGER", null, "不存在的人", null, null, SortBy.PRIORITY);

        assertThat(summary.tasks()).isEmpty();
        assertThat(summary.totalTasks()).isZero();
    }

    @Test
    void explicitDateRangeIsRespected() {
        HandoverSummary summary = service.summarize("DEVELOPER", "林小華", null,
                LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-02"), SortBy.PRIORITY);

        assertThat(summary.rawTaskCount()).isEqualTo(1);
        assertThat(summary.tasks().get(0).progressPercent()).isEqualTo(60);
    }

    @Test
    void rejectsReversedDateRange() {
        assertThatThrownBy(() -> service.summarize("DEVELOPER", "林小華", null,
                LocalDate.parse("2026-10-10"), LocalDate.parse("2026-10-01"), SortBy.PRIORITY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void delegatedSummaryRequiresActiveGrantAndKeepsEachProjectDateWindowPaired() throws Exception {
        LocalDate today = LocalDate.now();
        LocalDate projectAStart = today.minusDays(5);
        LocalDate projectBStart = today.minusDays(1);
        TaskPriority priority = TaskPriority.HIGH;
        repository.save(report("D1", today.minusDays(2), "委託人", "project-a",
                new StructuredTask("允許任務", 50, priority, false, null)));
        repository.save(report("D2", today.minusDays(2), "委託人", "project-b",
                new StructuredTask("超出專案期間", 40, priority, false, null)));
        repository.save(report("D3", today.minusDays(2), "委託人", "project-c",
                new StructuredTask("未授權專案", 20, priority, false, null)));
        repository.save(report("D4", projectAStart.minusDays(1), "委託人", "project-a",
                new StructuredTask("過早任務", 10, priority, false, null)));
        repository.save(report("D5", today.minusDays(1), "委託人", "project-a",
                new StructuredTask("請假至客戶端原因", 0, priority, true, "個人請假備註")));
        grant("delegate-uid", "委託人", "project-a", projectAStart, today);
        grant("delegate-uid", "委託人", "project-b", projectBStart, today);

        HandoverView result = service.summarizeForRequester(
                "DEVELOPER", "delegate-uid", "代理人", "委託人",
                projectAStart.minusDays(1), today, SortBy.PRIORITY);

        assertThat(result).isInstanceOf(DelegatedHandoverSummary.class);
        DelegatedHandoverSummary delegated = (DelegatedHandoverSummary) result;
        assertThat(delegated.tasks()).containsExactly(
                new DelegatedHandoverSummary.DelegatedTask("project-a", "允許任務", 50, priority, null));
        String json = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules()
                .writeValueAsString(delegated);
        assertThat(json).contains("\"project_id\"", "\"task_name\"", "\"progress_percent\"", "\"priority\"")
                .doesNotContain("rawTaskCount", "reportId", "statusCounts", "blockerNote", "個人請假備註");
    }

    @Test
    void dev2WithoutDelegationCannotReadDev1Reports() {
        assertThatThrownBy(() -> service.summarizeForRequester(
                "DEVELOPER", "dev2", "dev2@example.com", "dev2", "dev1",
                null, null, SortBy.PRIORITY, null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void activePrj01DelegationReturnsDeduplicatedTasksAndProgressTrendWithoutPerformanceScores() throws Exception {
        LocalDate today = LocalDate.now();
        LocalDate previousDate = today.minusDays(1);
        grant("dev2", "dev1", "PRJ-01", previousDate, today);
        repository.save(report("PRJ01-DAY1", previousDate, "dev1", "PRJ-01",
                new StructuredTask("進行 付款流程整合", 40, TaskPriority.HIGH, false, null)));
        repository.save(report("PRJ01-DAY2", today, "dev1", "PRJ-01",
                new StructuredTask("完成 付款流程整合", 80, TaskPriority.HIGH, false, null)));
        repository.save(report("PRJ02-SECRET", today, "dev1", "PRJ-02",
                new StructuredTask("機密專案功能", 90, TaskPriority.HIGH, false, null)));

        HandoverView result = service.summarizeForRequester(
                "DEVELOPER", "dev2", "dev2@example.com", "dev2", "dev1",
                previousDate, today, SortBy.PRIORITY, null, "PRJ-01");

        assertThat(result).isInstanceOf(DelegatedHandoverSummary.class);
        DelegatedHandoverSummary delegated = (DelegatedHandoverSummary) result;
        assertThat(delegated.tasks()).containsExactly(
                new DelegatedHandoverSummary.DelegatedTask(
                        "PRJ-01", "完成 付款流程整合", 80, TaskPriority.HIGH, null));
        assertThat(delegated.progressTrend())
                .extracting(DelegatedHandoverSummary.ProgressPoint::projectId)
                .containsOnly("PRJ-01");
        assertThat(delegated.progressTrend())
                .extracting(DelegatedHandoverSummary.ProgressPoint::date)
                .containsExactly(previousDate, today);
        assertThat(delegated.progressTrend())
                .extracting(DelegatedHandoverSummary.ProgressPoint::progress)
                .containsExactly(40.0, 80.0);
        String json = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules()
                .writeValueAsString(delegated);
        assertThat(json).contains("progressTrend", "PRJ-01", "\"date\"", "\"progress\"", "\"taskName\"")
                .doesNotContain("PRJ-02", "weighted", "score", "績效");
    }

    @Test
    void requestedProjectWithoutAnActiveGrantIsExplicitlyDenied() {
        LocalDate today = LocalDate.now();
        grant("dev2", "dev1", "PRJ-01", today.minusDays(2), today);

        assertThatThrownBy(() -> service.summarizeForRequester(
                "DEVELOPER", "dev2", "dev2@example.com", "dev2", "dev1",
                null, null, SortBy.PRIORITY, null, "PRJ-SEC-AUDIT"))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("PRJ-01", "PRJ-SEC-AUDIT", "權限不足");
    }

    @Test
    void omittedDelegatedDatesCoverTheGrantPeriodAndSqlFallsBackWhenSemanticIndexHasNoMatches() {
        LocalDate today = LocalDate.now();
        LocalDate grantStart = today.minusDays(30);
        LocalDate grantEnd = today.plusDays(22);
        grant("dev2-uid", "林小華", "PRJ-SDLC-CORE", grantStart, grantEnd);
        repository.save(report("CORE-OLD", grantStart.plusDays(2), "林小華", "PRJ-SDLC-CORE",
                new StructuredTask("已開始的核心任務", 20, TaskPriority.HIGH, false, null)));
        repository.save(report("CORE-RECENT", today.minusDays(1), "林小華", "PRJ-SDLC-CORE",
                new StructuredTask("近期核心任務", 65, TaskPriority.MEDIUM, false, null)));

        HandoverTaskVectorIndexer vectorIndexer = mock(HandoverTaskVectorIndexer.class);
        when(vectorIndexer.findRelevantReportIds(any(), any(), any(), any(), any())).thenReturn(List.of());
        HandoverService delegatedService = new HandoverService(
                repository, delegationRepository, vectorIndexer);

        DelegatedHandoverSummary result = (DelegatedHandoverSummary) delegatedService.summarizeForRequester(
                "DEVELOPER", "dev2-uid", "dev2@example.com", "陳大明", "林小華",
                null, null, SortBy.PRIORITY, "PRJ-SDLC-CORE 交接進度", "PRJ-SDLC-CORE");

        assertThat(result.tasks()).extracting(DelegatedHandoverSummary.DelegatedTask::taskName)
                .containsExactly("已開始的核心任務", "近期核心任務");
        verify(vectorIndexer).findRelevantReportIds(
                any(), any(), any(), org.mockito.ArgumentMatchers.eq(grantStart),
                org.mockito.ArgumentMatchers.eq(today));
    }

    @Test
    void dev2CannotQueryDev1ProjectOutsideTheirDelegation() {
        LocalDate today = LocalDate.now();
        grant("dev2", "dev1", "PRJ-01", today.minusDays(2), today);
        repository.save(report("PRJ01-ALLOWED", today, "dev1", "PRJ-01",
                new StructuredTask("允許專案任務", 50, TaskPriority.MEDIUM, false, null)));
        repository.save(report("PRJ02-SECRET", today, "dev1", "PRJ-02",
                new StructuredTask("機密專案功能", 90, TaskPriority.HIGH, false, null)));

        assertThatThrownBy(() -> service.summarizeForRequester(
                "DEVELOPER", "dev2", "dev2@example.com", "dev2", "dev1",
                today.minusDays(2), today, SortBy.PRIORITY, "PRJ-02 機密專案功能", "PRJ-02"))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("PRJ-01", "PRJ-02", "權限不足");
    }

    @Test
    void successfulDelegatedSummaryWritesAuditRecordForAuthorizedProject() {
        LocalDate today = LocalDate.now();
        repository.save(report("AUDIT-1", today, "委託人", "project-a",
                new StructuredTask("允許任務", 50, TaskPriority.HIGH, false, null)));
        grant("delegate-uid", "委託人", "project-a", today, today);
        ActionLogRepository actionLogs = new ActionLogRepository(database);
        LocalDateTime queryTime = LocalDateTime.of(2026, 12, 8, 14, 0);
        HandoverReadAuditService auditor = new HandoverReadAuditService(
                actionLogs, java.time.Clock.fixed(queryTime.atZone(ZoneId.systemDefault()).toInstant(),
                        ZoneId.systemDefault()));
        HandoverService auditedService = new HandoverService(
                repository, new HandoverDelegationRepository(database), null, auditor);

        HandoverView result = auditedService.summarizeForRequester(
                "DEVELOPER", "delegate-uid", "delegate@example.com", "代理人", "委託人",
                today, today, SortBy.PRIORITY, null);

        assertThat(result).isInstanceOf(DelegatedHandoverSummary.class);
        assertThat(actionLogs.list("delegate@example.com", 10)).singleElement().satisfies(entry -> {
            assertThat(entry.actionType()).isEqualTo(ActionLogRepository.HANDOVER_READ);
            assertThat(entry.status()).isEqualTo(ActionLogRepository.EXECUTED);
            assertThat(entry.summary()).contains(
                    "delegate_uid=delegate-uid", "delegator_author=委託人", "project_id=project-a");
            assertThat(entry.resultRef()).isEqualTo("project-a");
            assertThat(entry.createdAt()).isEqualTo(queryTime);
        });
    }

    @Test
    void delegatedSummaryDeniesMissingOrExpiredGrants() {
        assertThatThrownBy(() -> service.summarizeForRequester(
                "DEVELOPER", "delegate-uid", "代理人", "委託人", null, null, SortBy.PRIORITY))
                .isInstanceOf(AccessDeniedException.class);

        LocalDate today = LocalDate.now();
        grant("delegate-uid", "委託人", "project-b", today.minusDays(2), today.minusDays(1));
        assertThatThrownBy(() -> service.summarizeForRequester(
                "DEVELOPER", "delegate-uid", "代理人", "委託人", null, null, SortBy.PRIORITY))
                .isInstanceOf(AccessDeniedException.class);

        grant("delegate-uid", "委託人", "project-c", today.minusDays(1), today.plusDays(1));
        long delegationId = jdbc.queryForObject(
                "SELECT id FROM handover_delegations WHERE project_id = ?",
                Long.class, "project-c");
        assertThat(delegationRepository.revoke(delegationId, "委託人")).isTrue();
        assertThatThrownBy(() -> service.summarizeForRequester(
                "DEVELOPER", "delegate-uid", "代理人", "委託人", null, null, SortBy.PRIORITY))
                .isInstanceOf(AccessDeniedException.class);

        LocalDate yesterday = LocalDate.now().minusDays(1);
        grant("delegate-uid", "委託人", "project-a", yesterday.minusDays(5), yesterday);

        assertThatThrownBy(() -> service.summarizeForRequester(
                "DEVELOPER", "delegate-uid", "代理人", "委託人", null, null, SortBy.PRIORITY))
                .isInstanceOf(AccessDeniedException.class);
    }

    private void grant(String delegateUid, String author, String project, LocalDate start, LocalDate end) {
        jdbc.update("""
                INSERT INTO handover_delegations
                    (delegate_uid, delegator_author, project_id, start_date, end_date, status)
                VALUES (?, ?, ?, ?, ?, 'APPROVED')
                """, delegateUid, author, project, java.sql.Date.valueOf(start), java.sql.Date.valueOf(end));
    }
}
