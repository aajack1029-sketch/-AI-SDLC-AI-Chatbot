package com.example.demo.alerts;

import com.example.demo.ChatStatus;
import com.example.demo.report.AuthorResolver;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 停滯提醒 API：員工只看／確認自己的；只有主管可以手動觸發偵測。 */
@RestController
@RequestMapping("/api/v1/alerts")
public class AlertController {

    public record ErrorBody(ChatStatus status, String error) {}

    private final AlertService alertService;
    private final AuthorResolver authorResolver;

    public AlertController(AlertService alertService, AuthorResolver authorResolver) {
        this.alertService = alertService;
        this.authorResolver = authorResolver;
    }

    @GetMapping(produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> list(
            @RequestParam(required = false) String author,
            @RequestParam(defaultValue = "open") String status,
            Authentication authentication) {
        return ResponseEntity.ok(alertService.list(
                role(authentication), authorResolver.resolve(authentication).orElse(null),
                author, "all".equalsIgnoreCase(status)));
    }

    @PostMapping(value = "/{id}/ack", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> acknowledge(@PathVariable long id, Authentication authentication) {
        try {
            return ResponseEntity.ok(alertService.acknowledge(
                    id, role(authentication), authorResolver.resolve(authentication).orElse(null)));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest()
                    .body(new ErrorBody(ChatStatus.VALIDATION_ERROR, exception.getMessage()));
        }
    }

    @PostMapping(value = "/run", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> run(Authentication authentication) {
        if (!"MANAGER".equals(role(authentication))) {
            throw new AccessDeniedException("只有主管可以手動執行停滯偵測。");
        }
        return ResponseEntity.ok(alertService.runCheck());
    }

    private static String role(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("An authenticated user is required.");
        }
        boolean manager = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_MANAGER"::equals);
        return manager ? "MANAGER" : "DEVELOPER";
    }
}
