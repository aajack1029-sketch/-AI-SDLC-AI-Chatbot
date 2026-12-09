package com.example.demo.alerts;

import com.example.demo.ChatStatus;
import com.example.demo.report.AuthorResolver;
import com.example.demo.security.CurrentUserIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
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

    private static final Logger LOG = LoggerFactory.getLogger(AlertController.class);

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
        CurrentUserIdentity user = currentUser(authentication);
        return ResponseEntity.ok(alertService.list(
                user.role(), authorResolver.resolve(authentication).orElse(null),
                author, "all".equalsIgnoreCase(status)));
    }

    @PostMapping(value = "/{id}/ack", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> acknowledge(@PathVariable long id, Authentication authentication) {
        CurrentUserIdentity user = currentUser(authentication);
        try {
            return ResponseEntity.ok(alertService.acknowledge(
                    id, user.role(), authorResolver.resolve(authentication).orElse(null)));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest()
                    .body(new ErrorBody(ChatStatus.VALIDATION_ERROR, exception.getMessage()));
        }
    }

    @PostMapping(value = "/run", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> run(Authentication authentication) {
        CurrentUserIdentity user = currentUser(authentication);
        if (!"MANAGER".equals(user.role())) {
            throw new AccessDeniedException("只有主管可以手動執行停滯偵測。");
        }
        return ResponseEntity.ok(alertService.runCheck());
    }

    private static CurrentUserIdentity currentUser(Authentication authentication) {
        CurrentUserIdentity user = CurrentUserIdentity.from(authentication);
        user.log(LOG);
        return user;
    }
}
