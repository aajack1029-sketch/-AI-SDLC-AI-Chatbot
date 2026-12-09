package com.example.demo.onboarding;

import com.example.demo.ChatStatus;
import com.example.demo.report.AuthorResolver;
import com.example.demo.report.DailyReportSqlRepository;
import com.example.demo.report.DailyReportSqlRepository.AuthorTaskCount;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OnboardingFlowHandlerTests {

    private static final ZoneId ZONE = ZoneId.of("Asia/Taipei");
    private static final String EMAIL = "new@example.com";

    private EmbeddedDatabase database;
    private OnboardingRepository repository;
    private DailyReportSqlRepository reportRepository;
    private OnboardingFlowHandler handler;

    private static Clock clockOn(String date) {
        return Clock.fixed(Instant.parse(date + "T02:00:00Z"), ZONE);
    }

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new OnboardingRepository(database);
        reportRepository = mock(DailyReportSqlRepository.class);
        handlerOn("2026-11-28");
    }

    private void handlerOn(String date) {
        MentorService mentors = new MentorService(
                reportRepository,
                List.of(new MentorService.Module("前端", List.of("React", "打包"))),
                Map.of("陳大明", "chen@example.com"));
        handler = new OnboardingFlowHandler(
                new OnboardingFlowService(repository, new OnboardingStepCatalog()),
                mentors, mock(AuthorResolver.class), clockOn(date));
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void statusStartsOnDayOneAndListsTheStepsThatAreDueToday() {
        repository.createProfileIfAbsent(EMAIL, LocalDate.parse("2026-11-28"), "陳大明");

        OnboardingFlowHandler.Reply reply = handler.handle("新人導引進度", EMAIL, "林小華");

        assertThat(reply.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(reply.answer()).contains(
                "【新人導引進度】第 1 天 / 30 天（到職日 2026-11-28）",
                "已完成 0 / 10 步", "Mentor：陳大明（chen@example.com）",
                "現在該做的步驟：", "第 1 步（第 1 天起）領取設備並確認可登入",
                "參考文件：DOC-SOP-DAY1-001", "接下來：", "第 4 步（第 2 天起）安裝開發工具",
                "「完成第 N 步」");
    }

    @Test
    void completingAStepIsRecordedAndShownInTheNextStatus() {
        OnboardingFlowHandler.Reply done = handler.handle("完成第 1 步", EMAIL, "林小華");

        assertThat(done.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(done.answer()).startsWith("✅ 已記錄第 1 步完成：領取設備並確認可登入")
                .contains("已完成 1 / 10 步");
        assertThat(repository.completedSteps(EMAIL)).containsExactly(1);

        OnboardingFlowHandler.Reply status = handler.handle("新人導引進度", EMAIL, "林小華");
        assertThat(status.answer()).contains("已完成 1 / 10 步").doesNotContain("・第 1 步（第 1 天起）");
    }

    @Test
    void progressMovesOnAsDaysPass() {
        repository.createProfileIfAbsent(EMAIL, LocalDate.parse("2026-11-01"), null);
        handlerOn("2026-11-08");

        OnboardingFlowHandler.Reply reply = handler.handle("新人導引進度", EMAIL, null);

        assertThat(reply.answer()).contains("第 8 天 / 30 天", "另有 4 項待完成的步驟", "第 8 步（第 14 天起）")
                .doesNotContain("Mentor：");
    }

    @Test
    void rejectsAnUnknownStepNumberWithoutRecordingAnything() {
        OnboardingFlowHandler.Reply reply = handler.handle("完成第 42 步", EMAIL, null);

        assertThat(reply.status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(reply.answer()).contains("沒有第 42 步");
        assertThat(repository.completedSteps(EMAIL)).isEmpty();
    }

    @Test
    void celebratesWhenEveryStepIsDone() {
        for (int step = 1; step <= 10; step++) {
            handler.handle("完成第 " + step + " 步", EMAIL, null);
        }

        assertThat(handler.handle("新人導引進度", EMAIL, null).answer())
                .contains("已完成 10 / 10 步", "🎉 恭喜完成全部導引步驟");
    }

    @Test
    void tellsTheNewcomerWhoTheirMentorIs() {
        repository.createProfileIfAbsent(EMAIL, LocalDate.parse("2026-11-28"), "陳大明");
        assertThat(handler.handle("我的 Mentor 是誰", EMAIL, null).answer())
                .contains("你的 Mentor 是 陳大明（chen@example.com）", "第 3 步");

        assertThat(handler.handle("我的 Mentor 是誰", "nomentor@example.com", null).answer())
                .contains("還沒有指派 Mentor");
    }

    @Test
    void recommendsColleaguesByModuleWithoutNeedingALoginEmail() {
        when(reportRepository.countTasksByKeywords(any(), any())).thenReturn(List.of(
                new AuthorTaskCount("陳大明", 12), new AuthorTaskCount("林小華", 3)));

        OnboardingFlowHandler.Reply reply = handler.handle("前端打包的問題該問誰？", null, "林小華");

        assertThat(reply.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(reply.answer()).contains(
                "關於「前端」的問題", "1. 陳大明（相關任務 12 項）— 聯絡：chen@example.com", "整理好問題摘要");
        assertThat(reply.answer()).doesNotContain("2. 林小華");
    }

    @Test
    void moduleOwnerQuestionReturnsTheConfiguredDirectory() {
        MentorService mentors = new MentorService(reportRepository);
        handler = new OnboardingFlowHandler(
                new OnboardingFlowService(repository, new OnboardingStepCatalog()),
                mentors, mock(AuthorResolver.class), clockOn("2026-11-28"));

        OnboardingFlowHandler.Reply reply = handler.handle("模組負責人是誰", null, "黃雅婷");

        assertThat(reply.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(reply.answer()).contains(
                "【技術模組負責人】", "Backend Core", "林小華", "dev_test@example.com",
                "React UI & Charts", "陳大明", "DevOps & Ollama", "張威廉",
                "Data Pipeline", "李哲宇", "API Testing & Onboarding", "黃雅婷",
                "dev5_test@example.com");
        verifyNoInteractions(reportRepository);
    }

    @Test
    void asksForTheModuleWhenTheQuestionDoesNotMentionOne() {
        assertThat(handler.handle("這個問題該問誰？", null, "林小華").answer())
                .contains("請告訴我問題屬於哪個模組");
    }

    @Test
    void refusesProgressCommandsWhenTheLoginHasNoEmail() {
        OnboardingFlowHandler.Reply reply = handler.handle("完成第 1 步", null, null);

        assertThat(reply.status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(reply.answer()).contains("無法辨識");
    }

    @Test
    void progressOfOneNewcomerNeverLeaksToAnother() {
        handler.handle("完成第 1 步", "a@example.com", null);

        assertThat(handler.handle("新人導引進度", "b@example.com", null).answer())
                .contains("已完成 0 / 10 步");
    }
}
