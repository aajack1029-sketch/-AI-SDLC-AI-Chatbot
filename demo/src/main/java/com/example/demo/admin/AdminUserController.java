package com.example.demo.admin;

import com.example.demo.report.AuthorResolver;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;


/**
 * 後台使用者管理 API (Step 5f)：只有 ADMIN 角色可以呼叫 (見 SecurityConfig)。
 * CORS 只開放 GET／POST，所以變更角色用 POST。
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminUserController {

    public record CreateRequest(String email, String password, String role, String authorName) {}

    public record RoleRequest(String email, String role) {}

    public record ErrorBody(String error) {}

    private final AdminUserService service;
    private final AuthorResolver authorResolver;

    public AdminUserController(AdminUserService service, AuthorResolver authorResolver) {
        this.service = service;
        this.authorResolver = authorResolver;
    }

    @GetMapping(value = "/users", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> users() {
        return respond(service::list);
    }

    /** 目前登入的管理者自己的後台操作紀錄 (只有自己的，不是全部人的)。 */
    @GetMapping(value = "/history", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> history(Authentication authentication) {
        return ResponseEntity.ok(service.history(authorResolver.resolveEmail(authentication).orElse(null), 10));
    }

    @PostMapping(value = "/users", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> create(@RequestBody CreateRequest request, Authentication authentication) {
        String actor = authorResolver.resolveEmail(authentication).orElse(null);
        return create(actor, request);
    }

    @PostMapping(value = "/users/role", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> changeRole(@RequestBody RoleRequest request, Authentication authentication) {
        String actor = authorResolver.resolveEmail(authentication).orElse(null);
        return changeRole(actor, request);
    }

    ResponseEntity<?> create(String actor, CreateRequest request) {
        return respond(() -> service.create(actor, request.email(), request.password(), request.role(),
                request.authorName()));
    }

    ResponseEntity<?> changeRole(String actor, RoleRequest request) {
        return respond(() -> service.changeRole(actor, request.email(), request.role()));
    }

    private ResponseEntity<?> respond(java.util.function.Supplier<Object> call) {
        try {
            Object body = call.get();
            return ResponseEntity.ok(body);
        } catch (AdminException exception) {
            return ResponseEntity.status(statusOf(exception.kind())).body(new ErrorBody(exception.getMessage()));
        }
    }

    static HttpStatus statusOf(AdminException.Kind kind) {
        return switch (kind) {
            case INVALID -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
    }
}
