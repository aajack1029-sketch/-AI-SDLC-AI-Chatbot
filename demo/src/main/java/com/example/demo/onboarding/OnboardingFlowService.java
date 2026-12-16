package com.example.demo.onboarding;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

/**
 * 新人導引的狀態機：依到職天數 (Day 1～30) 與已完成的步驟，算出每一步是
 * 已完成 (DONE)、現在該做 (DUE) 或之後才輪到 (UPCOMING)。所有狀態都存在 SQL，對話中斷也不會遺失。
 */
@Service
public class OnboardingFlowService {

    public static final int PROGRAM_DAYS = 30;

    public enum StepState { DONE, DUE, UPCOMING }

    public record StepView(OnboardingStep step, StepState state) {}

    public record Status(
            LocalDate startDate,
            int dayNumber,
            String mentor,
            int totalSteps,
            int completedSteps,
            List<StepView> steps) {

        public boolean allDone() {
            return completedSteps >= totalSteps;
        }
    }

    private final OnboardingRepository repository;
    private final OnboardingStepCatalog catalog;
    private StartDateProposalRepository proposals;

    public OnboardingFlowService(OnboardingRepository repository, OnboardingStepCatalog catalog) {
        this.repository = repository;
        this.catalog = catalog;
    }

    /** 選擇性注入：有的話，新人第一次使用導引時會同步提出到職日提案 (Step 5c)。 */
    @Autowired(required = false)
    public void setProposals(StartDateProposalRepository proposals) {
        this.proposals = proposals;
    }

    /**
     * 第一次查詢的新人暫以「今天」為 Day 1；同時由 agent 提議正式到職日 (遇週末順延到下個工作日)，
     * 等主管核准。已經有到職資料的帳號 (例如由主管預先建立) 不會產生提案。
     */
    public Status status(String email, LocalDate today) {
        OnboardingRepository.Profile profile = ensureProfile(email, today);
        return build(profile, repository.completedSteps(email), today, catalog.steps());
    }

    /**
     * 只讀取、不建立資料：還沒有導引資料的帳號回傳空值 (不會因為看待辦中心就開始導引或提出到職日提案)。
     */
    public java.util.Optional<Status> peek(String email, LocalDate today) {
        return repository.findProfile(email)
                .map(profile -> build(profile, repository.completedSteps(email), today, catalog.steps()));
    }

    /** 標記步驟完成 (重複標記不會出錯)。步驟編號不存在時丟出 IllegalArgumentException。 */
    public Status complete(String email, int stepNumber, LocalDate today, LocalDateTime now) {
        boolean exists = catalog.steps().stream().anyMatch(step -> step.step() == stepNumber);
        if (!exists) {
            throw new IllegalArgumentException(
                    "沒有第 %d 步，導引共有 %d 步。".formatted(stepNumber, catalog.steps().size()));
        }
        ensureProfile(email, today);
        repository.markCompleted(email, stepNumber, now);
        return status(email, today);
    }

    private OnboardingRepository.Profile ensureProfile(String email, LocalDate today) {
        boolean existed = repository.findProfile(email).isPresent();
        OnboardingRepository.Profile profile = repository.createProfileIfAbsent(email, today, null);
        if (!existed && proposals != null) {
            try {
                proposals.proposeIfAbsent(email, StartDateRules.nextWorkday(today), LocalDateTime.now());
            } catch (RuntimeException exception) {
                // 提案失敗不應該讓新人看不到導引；主管之後仍可用資料檔直接設定到職日。
            }
        }
        return profile;
    }

    static Status build(
            OnboardingRepository.Profile profile, Set<Integer> completed,
            LocalDate today, List<OnboardingStep> steps) {
        int day = (int) Math.max(1, ChronoUnit.DAYS.between(profile.startDate(), today) + 1);
        List<StepView> views = steps.stream().map(step -> new StepView(step,
                completed.contains(step.step()) ? StepState.DONE
                        : step.dayFrom() <= day ? StepState.DUE : StepState.UPCOMING)).toList();
        int done = (int) views.stream().filter(view -> view.state() == StepState.DONE).count();
        return new Status(profile.startDate(), day, profile.mentor(), steps.size(), done, views);
    }
}
