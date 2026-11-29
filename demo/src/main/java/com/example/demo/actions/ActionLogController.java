package com.example.demo.actions;

import com.example.demo.report.AuthorResolver;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 操作紀錄 API：主管看全部、員工只看自己的。唯讀。 */
@RestController
@RequestMapping("/api/v1/actions")
public class ActionLogController {

    static final int MAX_LIMIT = 100;

    private final ActionLogRepository repository;
    private final AuthorResolver authorResolver;

    public ActionLogController(ActionLogRepository repository, AuthorResolver authorResolver) {
        this.repository = repository;
        this.authorResolver = authorResolver;
    }

    @GetMapping(produces = "application/json;charset=UTF-8")
    public ResponseEntity<List<ActionLogRepository.Entry>> list(
            @RequestParam(defaultValue = "30") int limit, Authentication authentication) {
        return ResponseEntity.ok(listFor(isManager(authentication),
                authorResolver.resolveEmail(authentication).orElse(null), limit));
    }

    List<ActionLogRepository.Entry> listFor(boolean manager, String email, int limit) {
        int bounded = Math.max(1, Math.min(limit, MAX_LIMIT));
        if (manager) {
            return repository.list(null, bounded);
        }
        if (email == null) {
            throw new AccessDeniedException("無法辨識登入帳號的 email，不能查看操作紀錄。");
        }
        return repository.list(email, bounded);
    }

    private static boolean isManager(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("An authenticated user is required.");
        }
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_MANAGER"::equals);
    }
}
