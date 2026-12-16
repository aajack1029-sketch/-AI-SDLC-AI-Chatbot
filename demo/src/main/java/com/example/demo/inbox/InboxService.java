package com.example.demo.inbox;

import com.example.demo.alerts.AlertRepository;
import com.example.demo.alerts.AlertService;
import com.example.demo.onboarding.OnboardingFlowService;
import com.example.demo.onboarding.StartDateProposalRepository;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 待辦中心 (審查待辦 14)：把「現在需要這個人處理的事」彙整成一份清單。
 * 只讀取現有資料，不新增資料表，也不發送 email 或推播。
 *
 * <ul>
 *   <li>主管：待核准的新人到職日、尚未確認的停滯提醒。</li>
 *   <li>員工：自己現在該做的新人導引步驟、自己尚未確認的停滯提醒。</li>
 * </ul>
 */
@Service
public class InboxService {

    static final int MAX_PER_TYPE = 10;
    public static final String START_DATE = "START_DATE_APPROVAL";
    public static final String ALERT = "ALERT";
    public static final String ONBOARDING = "ONBOARDING_STEP";

    /** @param type 項目種類；detail 為說明；action 為「去哪裡處理」的文字提示 */
    public record Item(String type, String title, String detail, String action) {
    }

    /** @param total 所有待辦的實際數量 (可能大於 items 的筆數，每種最多顯示 10 筆) */
    public record Inbox(String role, int total, List<Item> items) {
    }

    private final AlertService alertService;
    private final StartDateProposalRepository proposals;
    private final OnboardingFlowService onboarding;

    public InboxService(
            AlertService alertService, StartDateProposalRepository proposals, OnboardingFlowService onboarding) {
        this.alertService = alertService;
        this.proposals = proposals;
        this.onboarding = onboarding;
    }

    public Inbox forManager() {
        List<Item> items = new ArrayList<>();
        int total = 0;

        total += proposals.countPending();
        for (StartDateProposalRepository.Proposal proposal : proposals.listPending(MAX_PER_TYPE)) {
            items.add(new Item(START_DATE,
                    "待核准到職日：" + proposal.email(),
                    "建議到職日 %s（%s）".formatted(proposal.proposedDate(), weekday(proposal.proposedDate())),
                    "在聊天輸入「待核准的到職日」處理"));
        }

        List<AlertRepository.Alert> open = openAlerts(alertService.list("MANAGER", null, null, false));
        total += open.size();
        open.stream().limit(MAX_PER_TYPE).forEach(alert -> items.add(alertItem(alert, true)));
        return new Inbox("MANAGER", total, List.copyOf(items));
    }

    /** author、email 任一個沒有對應時，該部分會略過 (例如還沒對應到日報作者就看不到自己的提醒)。 */
    public Inbox forDeveloper(String author, String email, LocalDate today) {
        List<Item> items = new ArrayList<>();
        int total = 0;

        if (StringUtils.hasText(email)) {
            List<OnboardingFlowService.StepView> due = onboarding.peek(email, today)
                    .map(status -> status.steps().stream()
                            .filter(view -> view.state() == OnboardingFlowService.StepState.DUE).toList())
                    .orElse(List.of());
            total += due.size();
            due.stream().limit(MAX_PER_TYPE).forEach(view -> items.add(new Item(ONBOARDING,
                    "新人導引第 %d 步：%s".formatted(view.step().step(), view.step().title()),
                    "第 %d 天起：%s".formatted(view.step().dayFrom(), view.step().description()),
                    "做完後在聊天輸入「完成第 %d 步」".formatted(view.step().step()))));
        }

        if (StringUtils.hasText(author)) {
            List<AlertRepository.Alert> open = openAlerts(alertService.list("DEVELOPER", author, null, false));
            total += open.size();
            open.stream().limit(MAX_PER_TYPE).forEach(alert -> items.add(alertItem(alert, false)));
        }
        return new Inbox("DEVELOPER", total, List.copyOf(items));
    }

    private static List<AlertRepository.Alert> openAlerts(List<AlertRepository.Alert> alerts) {
        return alerts.stream().filter(alert -> AlertRepository.OPEN.equals(alert.status())).toList();
    }

    private static Item alertItem(AlertRepository.Alert alert, boolean showAuthor) {
        String title = showAuthor ? alert.author() + "｜" + alert.taskName() : alert.taskName();
        return new Item(ALERT, "停滯提醒：" + title,
                "已停滯約 %d 天・基準日 %s".formatted(alert.stagnantDays(), alert.asOf()),
                "在「🔔 提醒」面板按「確認」");
    }

    private static String weekday(LocalDate date) {
        return date.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.TAIWAN);
    }
}
