package com.example.demo.onboarding;

import com.example.demo.ChatStatus;
import com.example.demo.onboarding.OnboardingFlowService.StepState;
import com.example.demo.onboarding.OnboardingFlowService.StepView;
import com.example.demo.report.AuthorResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 聊天視窗的新人導引流程 (Step 3b)：查進度、標記步驟完成、查 Mentor、推薦該問誰。
 * 回覆全部由程式依 SQL 狀態排版，不經過 LLM，進度不會被「說錯」。
 * 這些寫入只影響使用者自己的導引進度，不會對外部系統做任何變更。
 */
@Component
public class OnboardingFlowHandler {

    public record Reply(String answer, ChatStatus status) {}

    private final OnboardingFlowService flowService;
    private final MentorService mentorService;
    private final AuthorResolver authorResolver;
    private final Clock clock;
    private StartDateProposalRepository proposals;

    @Autowired
    public OnboardingFlowHandler(
            OnboardingFlowService flowService, MentorService mentorService, AuthorResolver authorResolver) {
        this(flowService, mentorService, authorResolver, Clock.systemDefaultZone());
    }

    OnboardingFlowHandler(
            OnboardingFlowService flowService, MentorService mentorService,
            AuthorResolver authorResolver, Clock clock) {
        this.flowService = flowService;
        this.mentorService = mentorService;
        this.authorResolver = authorResolver;
        this.clock = clock;
    }

    /** 選擇性注入：有的話，進度回覆會附上到職日提案的狀態 (Step 5c)。 */
    @Autowired(required = false)
    public void setProposals(StartDateProposalRepository proposals) {
        this.proposals = proposals;
    }

    /** 以目前請求的登入身分 (Firebase JWT) 處理導引指令。 */
    public Reply handle(String userQuery) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return handle(userQuery,
                authorResolver.resolveEmail(authentication).orElse(null),
                authorResolver.resolve(authentication).orElse(null));
    }

    Reply handle(String userQuery, String email, String author) {
        OnboardingFlowRules.Command command = OnboardingFlowRules.parse(userQuery).orElse(null);
        if (command == null) {
            return new Reply("我沒有辨識出要做的導引操作。你可以說「新人導引進度」或「完成第 3 步」。",
                    ChatStatus.VALIDATION_ERROR);
        }
        if (command.kind() == OnboardingFlowRules.Kind.MENTOR_DIRECTORY) {
            return new Reply(formatModuleOwnership(mentorService.moduleOwners(userQuery)), ChatStatus.SUCCESS);
        }
        if (command.kind() == OnboardingFlowRules.Kind.MENTOR_RECOMMEND) {
            return new Reply(formatRecommendation(mentorService.recommend(userQuery, author)), ChatStatus.SUCCESS);
        }
        if (!StringUtils.hasText(email)) {
            return new Reply("無法辨識目前登入帳號的 email，無法查詢或記錄新人導引進度。", ChatStatus.VALIDATION_ERROR);
        }

        LocalDate today = LocalDate.now(clock);
        switch (command.kind()) {
            case COMPLETE_STEP -> {
                try {
                    OnboardingFlowService.Status status =
                            flowService.complete(email, command.stepNumber(), today, LocalDateTime.now(clock));
                    String title = status.steps().stream()
                            .filter(view -> view.step().step() == command.stepNumber())
                            .map(view -> view.step().title()).findFirst().orElse("");
                    return new Reply("✅ 已記錄第 %d 步完成：%s\n\n%s%s".formatted(
                            command.stepNumber(), title, formatStatus(status, contactOf(status)),
                            startDateNote(email)),
                            ChatStatus.SUCCESS);
                } catch (IllegalArgumentException exception) {
                    return new Reply(exception.getMessage(), ChatStatus.VALIDATION_ERROR);
                }
            }
            case MENTOR_ASSIGNED -> {
                OnboardingFlowService.Status status = flowService.status(email, today);
                return new Reply(formatAssignedMentor(status, contactOf(status)), ChatStatus.SUCCESS);
            }
            default -> {
                OnboardingFlowService.Status status = flowService.status(email, today);
                return new Reply(formatStatus(status, contactOf(status)) + startDateNote(email),
                        ChatStatus.SUCCESS);
            }
        }
    }

    /** 到職日提案的狀態說明：等待主管核准、已核准或已駁回；沒有提案 (主管預先建立) 時不加任何說明。 */
    String startDateNote(String email) {
        if (proposals == null) {
            return "";
        }
        return proposals.findByEmail(email).map(proposal -> switch (proposal.status()) {
            case StartDateProposalRepository.PENDING -> "\n\n📌 到職日尚待主管核准（目前暫以第一次使用導引的日期計算；"
                    + "主管可以說「待核准的到職日」處理）。";
            case StartDateProposalRepository.APPROVED -> "\n\n✅ 到職日已由主管核准（%s）。".formatted(
                    proposal.finalDate() == null ? proposal.proposedDate() : proposal.finalDate());
            case StartDateProposalRepository.REJECTED -> "\n\n⚠️ 主管駁回了到職日提議，目前仍暫以第一次使用導引的日期計算；"
                    + "請向主管確認正式到職日。";
            default -> "";
        }).orElse("");
    }

    private String contactOf(OnboardingFlowService.Status status) {
        return StringUtils.hasText(status.mentor()) ? mentorService.contactOf(status.mentor()) : null;
    }

    static String formatStatus(OnboardingFlowService.Status status, String mentorContact) {
        StringBuilder text = new StringBuilder("【新人導引進度】");
        if (status.dayNumber() <= OnboardingFlowService.PROGRAM_DAYS) {
            text.append("第 %d 天 / %d 天".formatted(status.dayNumber(), OnboardingFlowService.PROGRAM_DAYS));
        } else {
            text.append("已超過 %d 天（第 %d 天）".formatted(OnboardingFlowService.PROGRAM_DAYS, status.dayNumber()));
        }
        text.append("（到職日 %s）\n已完成 %d / %d 步".formatted(
                status.startDate(), status.completedSteps(), status.totalSteps()));
        if (StringUtils.hasText(status.mentor())) {
            text.append("　Mentor：").append(status.mentor());
            if (StringUtils.hasText(mentorContact)) {
                text.append("（").append(mentorContact).append("）");
            }
        }

        if (status.allDone()) {
            return text.append("\n\n🎉 恭喜完成全部導引步驟！").toString();
        }

        List<StepView> due = status.steps().stream().filter(view -> view.state() == StepState.DUE).toList();
        if (!due.isEmpty()) {
            text.append("\n\n現在該做的步驟：");
            due.stream().limit(3).forEach(view -> text.append(describe(view)));
            if (due.size() > 3) {
                text.append("\n…另有 %d 項待完成的步驟。".formatted(due.size() - 3));
            }
        }
        status.steps().stream().filter(view -> view.state() == StepState.UPCOMING).findFirst()
                .ifPresent(view -> text.append("\n\n接下來：").append(describe(view)));
        return text.append("\n\n做完一步後，輸入「完成第 N 步」就會記錄進度。").toString();
    }

    private static String describe(StepView view) {
        StringBuilder line = new StringBuilder("\n・第 %d 步（第 %d 天起）%s".formatted(
                view.step().step(), view.step().dayFrom(), view.step().title()));
        if (StringUtils.hasText(view.step().description())) {
            line.append("：").append(view.step().description());
        }
        if (StringUtils.hasText(view.step().docRef())) {
            line.append("　參考文件：").append(view.step().docRef()).append("（可以直接問我文件內容）");
        }
        return line.toString();
    }

    static String formatAssignedMentor(OnboardingFlowService.Status status, String contact) {
        if (!StringUtils.hasText(status.mentor())) {
            return "目前還沒有指派 Mentor，請洽部門主管。";
        }
        return "你的 Mentor 是 %s%s。每週一對一的時間可以在導引第 3 步與他約定。".formatted(
                status.mentor(), StringUtils.hasText(contact) ? "（" + contact + "）" : "");
    }

    static String formatRecommendation(MentorService.Result result) {
        if (result.matchedModules().isEmpty()) {
            return "請告訴我問題屬於哪個模組（前端、後端 / API、雲端 / DevOps、資安、AI / 資料），"
                    + "例如：「前端打包的問題該問誰？」";
        }
        String modules = String.join("、", result.matchedModules());
        if (result.recommendations().isEmpty()) {
            return "「%s」相關的問題，歷史日報中找不到合適的同仁，建議直接詢問你的 Mentor。".formatted(modules);
        }
        StringBuilder text = new StringBuilder("關於「%s」的問題，從歷史日報的任務統計來看，最熟悉的同仁是：".formatted(modules));
        int rank = 1;
        for (MentorService.Recommendation recommendation : result.recommendations()) {
            text.append("\n%d. %s（相關任務 %d 項）— 聯絡：%s".formatted(
                    rank++, recommendation.author(), recommendation.taskCount(), recommendation.contact()));
        }
        return text.append("\n\n提醒：這是依日報任務數量做的建議。找人之前，先整理好問題摘要（做了什麼、卡在哪、試過什麼），對方會更快進入狀況。")
                .toString();
    }

    static String formatModuleOwnership(List<MentorService.ModuleOwnership> ownerships) {
        if (ownerships.isEmpty()) {
            return "目前沒有設定技術模組負責人，請洽部門主管。";
        }
        StringBuilder text = new StringBuilder("【技術模組負責人】");
        for (MentorService.ModuleOwnership ownership : ownerships) {
            text.append("\n・").append(ownership.module()).append("：");
            if (ownership.owners().isEmpty()) {
                text.append("尚未設定負責人");
                continue;
            }
            text.append(ownership.owners().stream()
                    .map(owner -> "%s（聯絡：%s）".formatted(owner.author(), owner.contact()))
                    .collect(java.util.stream.Collectors.joining("、")));
        }
        return text.toString();
    }
}
