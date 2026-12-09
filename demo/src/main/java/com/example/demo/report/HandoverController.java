package com.example.demo.report;

import com.example.demo.ChatStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/handover")
public class HandoverController {

    private final HandoverService handoverService;
    private final AuthorResolver authorResolver;

    public HandoverController(HandoverService handoverService, AuthorResolver authorResolver) {
        this.handoverService = handoverService;
        this.authorResolver = authorResolver;
    }

    @GetMapping(value = "/summary", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> summary(
            @RequestParam(required = false) String author,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false, defaultValue = "priority") String sort,
            @RequestParam(required = false) String projectId,
            Authentication authentication) {
        String role = resolveRole(authentication);
        HandoverService.SortBy sortBy;
        try {
            sortBy = HandoverService.SortBy.valueOf(sort.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest()
                    .body(new ErrorBody(ChatStatus.VALIDATION_ERROR, "sort 只能是 priority 或 progress。"));
        }
        try {
            String requesterAuthor = authorResolver.resolve(authentication).orElse(null);
            boolean delegatedRequest = !"MANAGER".equalsIgnoreCase(role)
                    && StringUtils.hasText(author)
                    && (!StringUtils.hasText(requesterAuthor)
                        || !author.trim().equals(requesterAuthor.trim()));
            HandoverView summary = delegatedRequest
                    ? handoverService.summarizeForRequester(
                            role,
                            authorResolver.resolveUid(authentication).orElse(null),
                            authorResolver.resolveEmail(authentication).orElse(null),
                            requesterAuthor,
                            author,
                            from,
                            to,
                            sortBy,
                            null,
                            projectId)
                    : handoverService.summarize(role, requesterAuthor, author, from, to, sortBy);
            return ResponseEntity.ok(summary);
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest()
                    .body(new ErrorBody(ChatStatus.VALIDATION_ERROR, exception.getMessage()));
        }
    }

    @PostMapping(value = "/delegations/{id}/revoke", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> revokeDelegation(@PathVariable long id, Authentication authentication) {
        resolveRole(authentication);
        String requesterAuthor = authorResolver.resolve(authentication).orElse(null);
        if (!StringUtils.hasText(requesterAuthor)) {
            throw new AccessDeniedException("此登入帳號尚未對應到日報作者，無法撤銷代理委託。");
        }
        if (!handoverService.revokeDelegation(requesterAuthor, id)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(new RevokeResult(true));
    }

    public record RevokeResult(boolean revoked) {}

    private static String resolveRole(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("An authenticated user is required.");
        }
        boolean manager = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_MANAGER"::equals);
        if (manager) {
            return "MANAGER";
        }
        boolean developer = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_DEVELOPER"::equals);
        if (developer) {
            return "DEVELOPER";
        }
        throw new AccessDeniedException("A DEVELOPER or MANAGER role is required.");
    }

    public record ErrorBody(ChatStatus status, String error) {}
}
