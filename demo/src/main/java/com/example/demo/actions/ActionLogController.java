package com.example.demo.actions;

import com.example.demo.report.AuthorResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 操作紀錄 API (唯讀＋分享管理)。員工只看自己的；主管看自己的，加上「員工主動分享、且尚未到期」的紀錄。
 * 分享要由員工在聊天中要求 agent 並確認 (見 {@link ActionShareHandler})，這裡只提供查詢與取消。
 */
@RestController
@RequestMapping("/api/v1/actions")
public class ActionLogController {

    static final int MAX_LIMIT = 100;

    public record ShareStatus(boolean shared, LocalDateTime sharedAt, LocalDateTime expiresAt) {}

    private final ActionLogRepository repository;
    private final ActionLogShareRepository shares;
    private final AuthorResolver authorResolver;
    private final Clock clock;

    @Autowired
    public ActionLogController(ActionLogRepository repository, ActionLogShareRepository shares,
                               AuthorResolver authorResolver) {
        this(repository, shares, authorResolver, Clock.systemDefaultZone());
    }

    ActionLogController(ActionLogRepository repository, ActionLogShareRepository shares,
                        AuthorResolver authorResolver, Clock clock) {
        this.repository = repository;
        this.shares = shares;
        this.authorResolver = authorResolver;
        this.clock = clock;
    }

    @GetMapping(produces = "application/json;charset=UTF-8")
    public ResponseEntity<List<ActionLogRepository.Entry>> list(
            @RequestParam(defaultValue = "30") int limit, Authentication authentication) {
        return ResponseEntity.ok(listFor("MANAGER".equals(requireRole(authentication)),
                authorResolver.resolveEmail(authentication).orElse(null), limit));
    }

    /** 目前登入者自己的分享狀態 (給前端面板顯示)。主管沒有分享的概念，永遠回傳未分享。 */
    @GetMapping(value = "/share", produces = "application/json;charset=UTF-8")
    public ResponseEntity<ShareStatus> shareStatus(Authentication authentication) {
        String role = requireRole(authentication);
        String email = authorResolver.resolveEmail(authentication).orElse(null);
        return ResponseEntity.ok(statusFor(role, email));
    }

    /** 員工隨時可以收回分享 (收回會讓主管看得到的範圍變小，所以不需要再確認)，並留稽核紀錄。 */
    @PostMapping(value = "/share/revoke", produces = "application/json;charset=UTF-8")
    public ResponseEntity<ShareStatus> revokeShare(Authentication authentication) {
        String role = requireRole(authentication);
        String email = authorResolver.resolveEmail(authentication).orElse(null);
        return ResponseEntity.ok(revoke(role, email));
    }

    List<ActionLogRepository.Entry> listFor(boolean manager, String email, int limit) {
        int bounded = Math.max(1, Math.min(limit, MAX_LIMIT));
        if (manager) {
            return repository.listVisibleToManager(email, LocalDateTime.now(clock), bounded);
        }
        if (email == null) {
            throw new AccessDeniedException("無法辨識登入帳號的 email，不能查看操作紀錄。");
        }
        return repository.list(email, bounded);
    }

    ShareStatus statusFor(String role, String email) {
        if ("MANAGER".equals(role) || email == null) {
            return new ShareStatus(false, null, null);
        }
        return shares.findActive(email, LocalDateTime.now(clock))
                .map(share -> new ShareStatus(true, share.sharedAt(), share.expiresAt()))
                .orElse(new ShareStatus(false, null, null));
    }

    ShareStatus revoke(String role, String email) {
        if ("MANAGER".equals(role) || email == null) {
            throw new AccessDeniedException("只有員工可以收回自己的分享。");
        }
        if (shares.revoke(email)) {
            repository.recordDone(email, role, ActionShareHandler.ACTION_TYPE, "取消分享操作紀錄給主管",
                    ActionLogRepository.EXECUTED, "已收回", LocalDateTime.now(clock));
        }
        return new ShareStatus(false, null, null);
    }

    private static String requireRole(Authentication authentication) {
        String role = ActionActor.role(authentication);
        if ("UNKNOWN".equals(role)) {
            throw new AccessDeniedException("An authenticated user is required.");
        }
        return role;
    }
}
