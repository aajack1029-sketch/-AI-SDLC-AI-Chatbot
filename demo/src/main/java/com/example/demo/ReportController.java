package com.example.demo;

import com.example.demo.dto.ExtractedDailyReport;
import com.example.demo.dto.RoleAccess;
import com.example.demo.report.AuthorResolver;
import com.example.demo.security.InputSanitizer;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reports")
@CrossOrigin(origins = "${app.cors.allowed-origin:http://localhost:5173}")
public class ReportController {

    private final VectorIngestionService ingestionService;
    private final InputSanitizer inputSanitizer;
    private final AuthorResolver authorResolver;

    private com.example.demo.security.RequestLimiter requestLimiter;

    /** 每人頻率與內容長度上限 (Step 5g)；沒有注入時不做限制。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setRequestLimiter(com.example.demo.security.RequestLimiter requestLimiter) {
        this.requestLimiter = requestLimiter;
    }

    public ReportController(
            VectorIngestionService ingestionService,
            InputSanitizer inputSanitizer,
            AuthorResolver authorResolver) {
        this.ingestionService = ingestionService;
        this.inputSanitizer = inputSanitizer;
        this.authorResolver = authorResolver;
    }

    @PostMapping(
            value = "/ingest",
            consumes = "application/json",
            produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> ingestReport(
            @RequestBody RawReportRequest request, Authentication authentication) {
        RoleAccess authenticatedRole = resolveRole(authentication);
        if (request == null || !StringUtils.hasText(request.rawText())) {
            return ResponseEntity.badRequest()
                    .body(new ErrorResponse(ChatStatus.VALIDATION_ERROR, "請輸入有效的日報內容。"));
        }
        if (requestLimiter != null && requestLimiter.reportTooLong(request.rawText())) {
            return ResponseEntity.badRequest()
                    .body(new ErrorResponse(ChatStatus.VALIDATION_ERROR,
                            "日報內容太長了（上限 %d 字），請分段輸入。".formatted(requestLimiter.maxReportLength())));
        }
        if (requestLimiter != null && !requestLimiter.tryAcquire(userKey(authentication))) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS)
                    .header(org.springframework.http.HttpHeaders.RETRY_AFTER, "60")
                    .body(new ErrorResponse(ChatStatus.ERROR, "請求太頻繁了，請稍候一分鐘再試。"));
        }
        if (inputSanitizer.containsPromptInjection(request.rawText())) {
            return ResponseEntity.badRequest()
                    .body(new ErrorResponse(
                            ChatStatus.GUARDRAIL_BLOCKED,
                            "日報內容包含不允許的指令，系統已拒絕寫入。"));
        }

        String author = authorResolver.resolve(authentication).orElse(null);
        if (authenticatedRole == RoleAccess.DEVELOPER && !StringUtils.hasText(author)) {
            // 員工必須能對應到同仁姓名，否則日報會記在 LLM 從文字猜的名字底下 (Step 5g)
            return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN)
                    .body(new ErrorResponse(ChatStatus.RBAC_DENIED,
                            "找不到您的帳號對應的同仁姓名，無法新增日報。請聯絡管理員設定。"));
        }
        String authorUid = StringUtils.hasText(author)
                ? authorResolver.resolveUid(authentication).orElse(null)
                : null;
        ExtractedDailyReport savedReport =
                ingestionService.ingestRawReport(request.rawText(), authenticatedRole, author, authorUid);
        return ResponseEntity.ok(new IngestResponse("INGESTED", savedReport));
    }

    private static String userKey(Authentication authentication) {
        return authentication == null ? null : authentication.getName();
    }

    private RoleAccess resolveRole(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("An authenticated user is required.");
        }

        boolean isManager = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_MANAGER"::equals);
        if (isManager) {
            return RoleAccess.MANAGER;
        }
        boolean isDeveloper = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_DEVELOPER"::equals);
        if (isDeveloper) {
            return RoleAccess.DEVELOPER;
        }
        throw new AccessDeniedException("A DEVELOPER or MANAGER role is required.");
    }

    public record RawReportRequest(String rawText) {}

    public record IngestResponse(String status, ExtractedDailyReport data) {}

    public record ErrorResponse(ChatStatus status, String error) {}
}
