package com.example.demo.analytics;

import com.example.demo.ChatStatus;
import com.example.demo.report.AuthorResolver;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** 每週進度趨勢 API：員工只看自己，主管可看全部或指定同仁。 */
@RestController
@RequestMapping("/api/v1/analytics")
public class PerformanceController {

    public record ErrorBody(ChatStatus status, String error) {}

    private final PerformanceService performanceService;
    private final AuthorResolver authorResolver;

    public PerformanceController(PerformanceService performanceService, AuthorResolver authorResolver) {
        this.performanceService = performanceService;
        this.authorResolver = authorResolver;
    }

    @GetMapping(value = "/weekly", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> weekly(
            @RequestParam(required = false) String author,
            @RequestParam(required = false) Integer weeks,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("An authenticated user is required.");
        }
        boolean manager = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_MANAGER"::equals);
        try {
            return ResponseEntity.ok(performanceService.weekly(
                    manager ? "MANAGER" : "DEVELOPER",
                    authorResolver.resolve(authentication).orElse(null), author, weeks, asOf));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest()
                    .body(new ErrorBody(ChatStatus.VALIDATION_ERROR, exception.getMessage()));
        }
    }
}
