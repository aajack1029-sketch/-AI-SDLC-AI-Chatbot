package com.example.demo.onboarding;

import com.example.demo.ChatStatus;
import com.example.demo.report.AuthorResolver;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 新人導引進度 API：前端的進度面板使用 (只會讀寫登入者自己的進度)。 */
@RestController
@RequestMapping("/api/v1/onboarding")
public class OnboardingController {

    public record StepItem(
            int step, int dayFrom, String title, String description, String docRef, String state) {}

    public record ProgressResponse(
            String startDate, int dayNumber, int programDays, String mentor, String mentorContact,
            int totalSteps, int completedSteps, List<StepItem> steps) {}

    public record ErrorBody(ChatStatus status, String error) {}

    private final OnboardingFlowService flowService;
    private final MentorService mentorService;
    private final AuthorResolver authorResolver;
    private final Clock clock = Clock.systemDefaultZone();

    public OnboardingController(
            OnboardingFlowService flowService, MentorService mentorService, AuthorResolver authorResolver) {
        this.flowService = flowService;
        this.mentorService = mentorService;
        this.authorResolver = authorResolver;
    }

    @GetMapping(value = "/progress", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> progress(Authentication authentication) {
        String email = authorResolver.resolveEmail(authentication).orElse(null);
        if (!StringUtils.hasText(email)) {
            return missingEmail();
        }
        return ResponseEntity.ok(toResponse(flowService.status(email, LocalDate.now(clock))));
    }

    @PostMapping(value = "/steps/{step}/complete", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> complete(@PathVariable int step, Authentication authentication) {
        String email = authorResolver.resolveEmail(authentication).orElse(null);
        if (!StringUtils.hasText(email)) {
            return missingEmail();
        }
        try {
            return ResponseEntity.ok(toResponse(flowService.complete(
                    email, step, LocalDate.now(clock), LocalDateTime.now(clock))));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest()
                    .body(new ErrorBody(ChatStatus.VALIDATION_ERROR, exception.getMessage()));
        }
    }

    private static ResponseEntity<ErrorBody> missingEmail() {
        return ResponseEntity.badRequest().body(new ErrorBody(
                ChatStatus.VALIDATION_ERROR, "無法辨識目前登入帳號的 email，無法讀取新人導引進度。"));
    }

    private ProgressResponse toResponse(OnboardingFlowService.Status status) {
        String mentor = StringUtils.hasText(status.mentor()) ? status.mentor() : null;
        return new ProgressResponse(
                status.startDate().toString(),
                status.dayNumber(),
                OnboardingFlowService.PROGRAM_DAYS,
                mentor,
                mentor == null ? null : mentorService.contactOf(mentor),
                status.totalSteps(),
                status.completedSteps(),
                status.steps().stream().map(view -> new StepItem(
                        view.step().step(), view.step().dayFrom(), view.step().title(),
                        view.step().description(), view.step().docRef(), view.state().name())).toList());
    }
}
