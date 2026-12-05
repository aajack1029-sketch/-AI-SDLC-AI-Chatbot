package com.example.demo.analytics;

import com.example.demo.ChatStatus;
import com.example.demo.report.AuthorResolver;
import com.example.demo.report.DailyReportSqlRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnalyticsChatHandlerTests {

    private final StagnationService service = mock(StagnationService.class);
    private final DailyReportSqlRepository repository = mock(DailyReportSqlRepository.class);
    private final AnalyticsChatHandler handler =
            new AnalyticsChatHandler(service, repository, mock(AuthorResolver.class));

    private static StagnationService.Item item(String author, boolean blocked) {
        return new StagnationService.Item(author, "整合 SSO 登入流程", 5,
                LocalDate.parse("2026-11-09"), LocalDate.parse("2026-11-27"), 30, 35, blocked,
                blocked ? "等待後端規格" : null,
                blocked ? List.of(StagnationService.Reason.NO_PROGRESS, StagnationService.Reason.BLOCKED)
                        : List.of(StagnationService.Reason.NO_PROGRESS), 18);
    }

    @Test
    void formatsFactsFromTheReportWithTheCriteria() {
        when(repository.findAuthors()).thenReturn(List.of("陳大明", "林小華"));
        when(service.detect("MANAGER", null, null, null)).thenReturn(new StagnationService.Report(
                LocalDate.parse("2026-11-27"), LocalDate.parse("2026-11-07"), 21, 2,
                List.of(item("陳大明", true), item("林小華", false))));

        AnalyticsChatHandler.Reply reply = handler.handle("哪些任務停滯了", "MANAGER", null);

        assertThat(reply.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(reply.answer()).contains(
                "【停滯任務偵測】2026-11-07 ～ 2026-11-27", "共 2 項需要關注",
                "1. 陳大明｜整合 SSO 登入流程：30% → 35%，5 次回報，已停滯約 18 天",
                "🚧 連續卡關：等待後端規格", "2. 林小華｜", "判斷條件：近 21 天");
    }

    @Test
    void aPeriodInTheQuestionIsPassedToTheAnalysisInsteadOfTheLatestReportDate() {
        when(repository.findAuthors()).thenReturn(List.of("陳大明", "林小華"));
        when(service.detect("MANAGER", null, null, LocalDate.parse("2026-10-07"), LocalDate.parse("2026-10-05")))
                .thenReturn(new StagnationService.Report(
                        LocalDate.parse("2026-10-07"), LocalDate.parse("2026-10-05"), 3, 2, List.of()));

        AnalyticsChatHandler.Reply reply = handler.handle(
                "請幫我分析十月份第二週（10/05 - 10/07）X 專案的整體進度是否停滯？", "MANAGER", null,
                LocalDate.parse("2026-12-05"));

        assertThat(reply.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(reply.answer()).startsWith("已依您問題中的日期，以 2026-10-07 為分析基準日。")
                .contains("2026-10-05 ～ 2026-10-07", "沒有發現停滯的任務", "判斷條件：近 3 天");
    }

    @Test
    void aSingleDateInTheQuestionBecomesTheAsOfDate() {
        when(repository.findAuthors()).thenReturn(List.of("陳大明"));
        when(service.detect("MANAGER", null, null, LocalDate.parse("2026-10-07"), null))
                .thenReturn(new StagnationService.Report(
                        LocalDate.parse("2026-10-07"), LocalDate.parse("2026-09-17"), 21, 1, List.of()));

        AnalyticsChatHandler.Reply reply = handler.handle(
                "10/07 時有哪些任務停滯了", "MANAGER", null, LocalDate.parse("2026-12-05"));

        assertThat(reply.answer()).startsWith("已依您問題中的日期，以 2026-10-07 為分析基準日。");
    }

    @Test
    void formatShowsTheConfiguredConditionCountAndCurrentlyBlockedWording() {
        StagnationService.Item item = new StagnationService.Item("林小華", "設計報表匯出功能", 3,
                LocalDate.parse("2026-11-09"), LocalDate.parse("2026-11-20"), 20, 70, true, "等待設計稿",
                List.of(StagnationService.Reason.CURRENTLY_BLOCKED), 7);

        String text = AnalyticsChatHandler.format(new StagnationService.Report(
                LocalDate.parse("2026-11-27"), LocalDate.parse("2026-11-07"), 21, 1, List.of(item), 3));

        assertThat(text).contains("符合下列任 3 項", "🚧 目前卡關：等待設計稿").doesNotContain("連續卡關：");
    }

    @Test
    void mentionedColleagueIsPassedToTheService() {
        when(repository.findAuthors()).thenReturn(List.of("陳大明", "林小華"));
        when(service.detect("MANAGER", null, "陳大明", null)).thenReturn(new StagnationService.Report(
                LocalDate.parse("2026-11-27"), LocalDate.parse("2026-11-07"), 21, 1, List.of()));

        assertThat(handler.handle("陳大明有哪些任務停滯", "MANAGER", null).answer())
                .contains("沒有發現停滯的任務", "檢查 1 位同仁");
    }

    @Test
    void permissionErrorsBecomeAnRbacDeniedReply() {
        when(repository.findAuthors()).thenReturn(List.of("陳大明", "林小華"));
        when(service.detect(any(), any(), any(), isNull())).thenThrow(
                new org.springframework.security.access.AccessDeniedException("員工只能查詢自己的停滯任務。"));

        AnalyticsChatHandler.Reply reply = handler.handle("陳大明有哪些任務停滯", "DEVELOPER", "林小華");

        assertThat(reply.status()).isEqualTo(ChatStatus.RBAC_DENIED);
        assertThat(reply.answer()).contains("員工只能查詢自己");
    }

    @Test
    void limitsTheListAndHandlesNoData() {
        List<StagnationService.Item> many = java.util.stream.IntStream.range(0, 12)
                .mapToObj(i -> item("同仁" + i, false)).toList();
        String text = AnalyticsChatHandler.format(new StagnationService.Report(
                LocalDate.parse("2026-11-27"), LocalDate.parse("2026-11-07"), 21, 12, many));

        assertThat(text).contains("共 12 項", "10. 同仁9", "…另有 2 項").doesNotContain("11. 同仁10");
        assertThat(AnalyticsChatHandler.format(new StagnationService.Report(null, null, 21, 0, List.of())))
                .contains("沒有可分析的日報資料");
    }
}
