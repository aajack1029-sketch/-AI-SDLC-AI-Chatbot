package com.example.demo;

import com.example.demo.actions.ActionCard;
import com.example.demo.report.DelegatedHandoverSummary;
import com.example.demo.security.RequestLimiter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/chat")
@CrossOrigin(origins = "${app.cors.allowed-origin:http://localhost:5173}")
public class ChatController {

    private final ChatAssistantService chatAssistantService;

    private RequestLimiter requestLimiter;

    public ChatController(ChatAssistantService chatAssistantService) {
        this.chatAssistantService = chatAssistantService;
    }

    /** 每人頻率與內容長度上限 (Step 5g)；沒有注入時不做限制。 */
    @Autowired(required = false)
    public void setRequestLimiter(RequestLimiter requestLimiter) {
        this.requestLimiter = requestLimiter;
    }

    /** 評測用：開啟後在回應標頭 X-Eval-Metrics 附上 Gemini 呼叫次數與分段耗時 (Step 5h)。預設關閉。 */
    @org.springframework.beans.factory.annotation.Value("${app.eval.metrics-enabled:false}")
    private boolean evalMetricsEnabled;

    private static final com.fasterxml.jackson.databind.ObjectMapper METRICS_JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private com.example.demo.monitoring.MonitoringService monitoringService;

    /** 系統監控 (審查待辦 12)：有注入時，每個走到業務邏輯的請求都會記下統計 (不含內容)。 */
    @Autowired(required = false)
    public void setMonitoringService(com.example.demo.monitoring.MonitoringService monitoringService) {
        this.monitoringService = monitoringService;
    }

    @PostMapping(value = "/query", produces = "application/json;charset=UTF-8")
    public ResponseEntity<ChatResponse> query(
            @RequestBody ChatRequest request, Authentication authentication) {
        if (!evalMetricsEnabled && monitoringService == null) {
            return handleQuery(request, authentication);
        }
        RequestMetrics.begin();
        try {
            ResponseEntity<ChatResponse> response = handleQuery(request, authentication);
            recordMonitoring(response);
            if (!evalMetricsEnabled) {
                return response;
            }
            return ResponseEntity.status(response.getStatusCode())
                    .headers(response.getHeaders())
                    .header(RequestMetrics.HEADER, metricsHeaderValue())
                    .body(response.getBody());
        } finally {
            RequestMetrics.clear();
        }
    }

    /** 只記 2xx 回應：格式錯誤 (400)、被頻率限制 (429) 的請求沒有走到業務邏輯，不納入。 */
    private void recordMonitoring(ResponseEntity<ChatResponse> response) {
        ChatResponse body = response.getBody();
        RequestMetrics.Snapshot snapshot = RequestMetrics.snapshot();
        if (monitoringService == null || body == null || snapshot == null
                || !response.getStatusCode().is2xxSuccessful()) {
            return;
        }
        monitoringService.record(
                body.intent() == null ? null : body.intent().name(),
                body.status(), snapshot.serverMs(), snapshot);
    }

    private static String metricsHeaderValue() {
        RequestMetrics.Snapshot snapshot = RequestMetrics.snapshot();
        if (snapshot == null) {
            return "{}";
        }
        try {
            return METRICS_JSON.writeValueAsString(java.util.Map.of(
                    "gemini_calls", snapshot.geminiCalls(),
                    "counts", snapshot.counts(),
                    "stages_ms", snapshot.stagesMs(),
                    "server_ms", snapshot.serverMs()));
        } catch (Exception exception) {
            return "{}";
        }
    }

    private ResponseEntity<ChatResponse> handleQuery(ChatRequest request, Authentication authentication) {
        if (request == null || !StringUtils.hasText(request.message())) {
            return ResponseEntity.badRequest().body(new ChatResponse(
                    ChatStatus.VALIDATION_ERROR, "請輸入有效的提問內容！"));
        }
        if (requestLimiter != null && requestLimiter.messageTooLong(request.message())) {
            return ResponseEntity.badRequest().body(new ChatResponse(
                    ChatStatus.VALIDATION_ERROR,
                    "提問太長了（上限 %d 字），請縮短後再送出。".formatted(requestLimiter.maxMessageLength())));
        }
        if (StringUtils.hasText(request.conversationId()) && !isValidConversationId(request.conversationId())) {
            return ResponseEntity.badRequest().body(new ChatResponse(
                    ChatStatus.VALIDATION_ERROR, "請提供有效的對話識別碼！"));
        }

        String role = resolveRole(authentication);
        if (request.filters() != null && request.filters().number() != null
                && request.filters().number() < 1) {
            return ResponseEntity.badRequest().body(new ChatResponse(
                    ChatStatus.VALIDATION_ERROR, "GitHub 事件編號必須大於零。"));
        }
        String userId = resolveUserId(authentication);
        if (requestLimiter != null && !requestLimiter.tryAcquire(userId)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, "60")
                    .body(new ChatResponse(ChatStatus.ERROR, "請求太頻繁了，請稍候一分鐘再試。"));
        }
        String conversationId = StringUtils.hasText(request.conversationId())
                ? request.conversationId()
                : UUID.randomUUID().toString();
        ChatAssistantService.ChatResult result = request.filters() == null
                ? chatAssistantService.respondForUser(userId, conversationId, request.message(), role)
                : chatAssistantService.respondForUser(
                        userId, conversationId, request.message(), role, request.filters());
        return ResponseEntity.ok(new ChatResponse(
                result.status(), result.answer(), result.intent(), result.intents(), result.references(),
                result.action(), result.progressTrend()));
    }

    private static boolean isValidConversationId(String conversationId) {
        try {
            return UUID.fromString(conversationId).toString().equalsIgnoreCase(conversationId);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private String resolveRole(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("An authenticated user is required.");
        }
        boolean isManager = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_MANAGER"::equals);
        if (isManager) {
            return "MANAGER";
        }
        boolean isDeveloper = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_DEVELOPER"::equals);
        if (isDeveloper) {
            return "DEVELOPER";
        }
        // ADMIN 只能管理帳號，職責分離：不可使用聊天與 RAG。
        throw new AccessDeniedException("A DEVELOPER or MANAGER role is required.");
    }

    private String resolveUserId(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof Jwt jwt)
                || !StringUtils.hasText(jwt.getSubject())) {
            throw new AccessDeniedException("An authenticated Firebase user ID is required.");
        }
        return jwt.getSubject();
    }

    // 使用 Java Record 作為 DTO (不可變、自動產生 Getter/Constructor/Equals/ToString)
    public record ChatRequest(String message, String role, GitHubEventFilters filters, String conversationId) {}

    public record ChatResponse(
            ChatStatus status,
            String answer,
            IntentCategory intent,
            List<IntentCategory> intents,
            List<ChatAssistantService.ChatSource> references,
            ActionCard action,
            List<DelegatedHandoverSummary.ProgressPoint> progressTrend) {
        public ChatResponse {
            if (status == null) {
                throw new IllegalArgumentException("status must not be null");
            }
            if (answer == null) {
                throw new IllegalArgumentException("answer must not be null");
            }
            intents = intents == null ? List.of() : List.copyOf(intents);
            references = references == null ? List.of() : List.copyOf(references);
            progressTrend = progressTrend == null ? List.of() : List.copyOf(progressTrend);
        }

        public ChatResponse(
                ChatStatus status, String answer, IntentCategory intent, List<IntentCategory> intents,
                List<ChatAssistantService.ChatSource> references, ActionCard action) {
            this(status, answer, intent, intents, references, action, List.of());
        }

        public ChatResponse(
                ChatStatus status, String answer, IntentCategory intent, List<IntentCategory> intents,
                List<ChatAssistantService.ChatSource> references) {
            this(status, answer, intent, intents, references, null);
        }

        public ChatResponse(ChatStatus status, String answer) {
            this(status, answer, null, List.of(), List.of(), null);
        }

        public ChatResponse(
                ChatStatus status, String answer, IntentCategory intent, List<IntentCategory> intents) {
            this(status, answer, intent, intents, List.of());
        }
    }
}