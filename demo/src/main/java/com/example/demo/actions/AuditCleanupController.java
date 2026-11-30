package com.example.demo.actions;

import com.example.demo.ChatStatus;
import com.example.demo.actions.AuditCleanupRepository.Request;
import com.example.demo.report.AuthorResolver;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 操作紀錄清理 API：只有主管可以查看、檢查、確認或略過。 */
@RestController
@RequestMapping("/api/v1/actions/cleanup")
public class AuditCleanupController {

    public record Status(Request pending, int retentionDays) {}

    public record ErrorBody(ChatStatus status, String error) {}

    private final AuditCleanupService service;
    private final AuthorResolver authorResolver;

    public AuditCleanupController(AuditCleanupService service, AuthorResolver authorResolver) {
        this.service = service;
        this.authorResolver = authorResolver;
    }

    @GetMapping(produces = "application/json;charset=UTF-8")
    public ResponseEntity<Status> status(Authentication authentication) {
        requireManager(authentication);
        return ResponseEntity.ok(new Status(service.pending().orElse(null), service.retentionDays()));
    }

    /** 立即檢查是否有超過保留期限的紀錄 (只會提出請求，不會刪除)。 */
    @PostMapping(value = "/run", produces = "application/json;charset=UTF-8")
    public ResponseEntity<Status> run(Authentication authentication) {
        requireManager(authentication);
        return ResponseEntity.ok(new Status(service.proposeIfNeeded().orElse(null), service.retentionDays()));
    }

    @PostMapping(value = "/{id}/approve", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> approve(@PathVariable long id, Authentication authentication) {
        String email = requireManager(authentication);
        try {
            return ResponseEntity.ok(service.approve(id, email));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(new ErrorBody(ChatStatus.VALIDATION_ERROR, exception.getMessage()));
        }
    }

    @PostMapping(value = "/{id}/reject", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> reject(@PathVariable long id, Authentication authentication) {
        String email = requireManager(authentication);
        try {
            return ResponseEntity.ok(service.reject(id, email));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest().body(new ErrorBody(ChatStatus.VALIDATION_ERROR, exception.getMessage()));
        }
    }

    /** @return 主管的 email；沒有 email claim 時用固定文字，仍然留下稽核。 */
    private String requireManager(Authentication authentication) {
        if (!"MANAGER".equals(ActionActor.role(authentication))) {
            throw new AccessDeniedException("只有主管可以處理操作紀錄的清理。");
        }
        return authorResolver.resolveEmail(authentication).orElse("manager@unknown");
    }
}
