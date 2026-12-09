package com.example.demo.alerts;

import com.example.demo.ChatStatus;
import com.example.demo.alerts.AlertRepository.Alert;
import com.example.demo.analytics.AnalyticsChatHandler;
import com.example.demo.report.AuthorResolver;
import com.example.demo.report.DailyReportSqlRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 聊天視窗的「目前有哪些提醒」(Step 4c)：只列出尚未解除的停滯提醒，不會更動任何狀態。 */
@Component
public class AlertChatHandler {

    static final int MAX_LISTED = 10;
    private static final Pattern RULE = Pattern.compile(
            "停滯預警|預警清單|預警列表"
                    + "|(?:有哪些|有沒有|查看|我的|目前|最新|未處理|待處理).{0,4}(?:提醒|警示|警報)|停滯提醒|待處理提醒"
                    + "|[^\\s，,。]的(?:停滯)?(?:提醒|警示|警報)(?:清單|列表|事項)?(?!我)");

    public record Reply(String answer, ChatStatus status) {}

    private final AlertService alertService;
    private final DailyReportSqlRepository repository;
    private final AuthorResolver authorResolver;

    public AlertChatHandler(
            AlertService alertService, DailyReportSqlRepository repository, AuthorResolver authorResolver) {
        this.alertService = alertService;
        this.repository = repository;
        this.authorResolver = authorResolver;
    }

    public static boolean isAlertRequest(String userQuery) {
        return userQuery != null && RULE.matcher(userQuery.toLowerCase(Locale.ROOT)).find();
    }

    public Reply handle(String userQuery, String role) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return handle(userQuery, role, authorResolver.resolve(authentication).orElse(null));
    }

    Reply handle(String userQuery, String role, String requesterAuthor) {
        String requested = AnalyticsChatHandler.detectAuthor(userQuery, repository.findAuthors()).orElse(null);
        try {
            return new Reply(format(alertService.list(role, requesterAuthor, requested, false)),
                    ChatStatus.SUCCESS);
        } catch (AccessDeniedException exception) {
            return new Reply("在您的權限範圍內無法查看這些提醒：" + exception.getMessage(), ChatStatus.RBAC_DENIED);
        }
    }

    static String format(List<Alert> alerts) {
        if (alerts.isEmpty()) {
            return "目前沒有尚未解除的停滯提醒。系統會定時偵測，主管也可以在畫面上的「🔔 提醒」面板手動執行檢查。";
        }
        StringBuilder text = new StringBuilder("【停滯提醒】目前有 %d 則尚未解除的提醒：".formatted(alerts.size()));
        int index = 1;
        for (Alert alert : alerts.stream().limit(MAX_LISTED).toList()) {
            text.append("\n%d. %s｜%s：已停滯約 %d 天（%s）".formatted(index++, alert.author(), alert.taskName(),
                    alert.stagnantDays(),
                    AlertRepository.ACKNOWLEDGED.equals(alert.status()) ? "已確認" : "未確認"));
        }
        if (alerts.size() > MAX_LISTED) {
            text.append("\n…另有 %d 則。".formatted(alerts.size() - MAX_LISTED));
        }
        return text.append("\n\n在畫面上的「🔔 提醒」面板可以標記為已確認。").toString();
    }
}
