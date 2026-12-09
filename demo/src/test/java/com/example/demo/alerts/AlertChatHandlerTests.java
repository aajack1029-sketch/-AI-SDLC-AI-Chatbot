package com.example.demo.alerts;

import com.example.demo.ChatStatus;
import com.example.demo.alerts.AlertRepository.Alert;
import com.example.demo.report.AuthorResolver;
import com.example.demo.report.DailyReportSqlRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AlertChatHandlerTests {

    private final AlertService service = mock(AlertService.class);
    private final DailyReportSqlRepository repository = mock(DailyReportSqlRepository.class);
    private final AlertChatHandler handler = new AlertChatHandler(service, repository, mock(AuthorResolver.class));

    private static Alert alert(long id, String author, String status) {
        return new Alert(id, author, "整合 SSO 登入流程", "訊息", 18, LocalDate.parse("2026-11-27"), status,
                LocalDateTime.parse("2026-11-28T09:30:00"), LocalDateTime.parse("2026-11-28T09:30:00"));
    }

    @Test
    void recognisesAlertQuestionsOnly() {
        assertThat(AlertChatHandler.isAlertRequest("目前有哪些提醒？")).isTrue();
        assertThat(AlertChatHandler.isAlertRequest("我的停滯提醒")).isTrue();
        assertThat(AlertChatHandler.isAlertRequest("目前有哪些停滯預警？")).isTrue();
        assertThat(AlertChatHandler.isAlertRequest("列出目前所有停滯預警。")).isTrue();
        assertThat(AlertChatHandler.isAlertRequest("有沒有未處理的警示")).isTrue();
        assertThat(AlertChatHandler.isAlertRequest("陳大明的提醒")).isTrue();
        assertThat(AlertChatHandler.isAlertRequest("林小華的停滯警示")).isTrue();
        assertThat(AlertChatHandler.isAlertRequest("提醒我明天開會")).isFalse();
        assertThat(AlertChatHandler.isAlertRequest("明天開會的提醒我")).isFalse();
        assertThat(AlertChatHandler.isAlertRequest("哪些任務停滯了？")).isFalse();
        assertThat(AlertChatHandler.isAlertRequest("新人導引進度")).isFalse();
        assertThat(AlertChatHandler.isAlertRequest(null)).isFalse();
    }

    @Test
    void listsUnresolvedAlertsWithTheirAcknowledgement() {
        when(repository.findAuthors()).thenReturn(List.of("陳大明"));
        when(service.list("MANAGER", null, null, false)).thenReturn(List.of(
                alert(1, "陳大明", AlertRepository.OPEN), alert(2, "林小華", AlertRepository.ACKNOWLEDGED)));

        AlertChatHandler.Reply reply = handler.handle("目前有哪些提醒", "MANAGER", null);

        assertThat(reply.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(reply.answer()).contains("目前有 2 則", "1. 陳大明｜整合 SSO 登入流程：已停滯約 18 天（未確認）",
                "2. 林小華｜整合 SSO 登入流程：已停滯約 18 天（已確認）", "「🔔 提醒」面板");
    }

    @Test
    void emptyListLimitsAndPermissionErrors() {
        assertThat(AlertChatHandler.format(List.of())).contains("目前沒有尚未解除的停滯提醒");
        List<Alert> many = IntStream.range(0, 12).mapToObj(i -> alert(i, "同仁" + i, AlertRepository.OPEN)).toList();
        assertThat(AlertChatHandler.format(many)).contains("10. 同仁9", "…另有 2 則").doesNotContain("11. 同仁10");

        when(repository.findAuthors()).thenReturn(List.of("陳大明"));
        when(service.list("DEVELOPER", "林小華", "陳大明", false))
                .thenThrow(new AccessDeniedException("員工只能查看自己的提醒。"));
        assertThat(handler.handle("陳大明的提醒", "DEVELOPER", "林小華").status()).isEqualTo(ChatStatus.RBAC_DENIED);
    }
}
