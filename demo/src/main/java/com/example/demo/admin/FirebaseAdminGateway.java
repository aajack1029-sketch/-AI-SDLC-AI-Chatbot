package com.example.demo.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.auth.oauth2.GoogleCredentials;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 管理 Firebase 使用者 (Step 5f)。認證使用本機的 Google Application Default Credentials
 * (和 {@code scripts/firebase-admin} 相同：先 {@code gcloud auth application-default login})，不需要也不儲存金鑰檔。
 * <p>
 * 這裡直接用 JDK 內建的 {@link HttpClient} 呼叫 Identity Toolkit REST API，而不是 Firebase Admin SDK：
 * SDK 使用的 google-http-client 在部分環境會出現 "Not in GZIP format"；JDK HttpClient 不要求壓縮，不受影響。
 * 預設關閉 ({@code app.admin.enabled=false})；關閉或認證失敗時回報「尚未啟用」，不影響其他功能。
 */
@Slf4j
@Component
public class FirebaseAdminGateway implements FirebaseUserGateway {

    private static final String BASE = "https://identitytoolkit.googleapis.com/v1/projects/";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String SCOPE = "https://www.googleapis.com/auth/cloud-platform";
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 一次 REST 呼叫的結果。 */
    record Reply(int status, String body) { }

    /** 送出 HTTP 呼叫 (測試時替換成假的)。 */
    interface Transport {
        Reply send(String method, String url, Map<String, String> headers, String body) throws IOException;
    }

    private final boolean enabled;
    private final String projectId;
    private final Transport transport;
    private volatile String cachedToken;
    private volatile Instant tokenExpiry = Instant.EPOCH;
    private volatile String quotaProject;

    @Autowired
    public FirebaseAdminGateway(
            @Value("${app.admin.enabled:false}") boolean enabled,
            @Value("${app.security.jwt.audience}") String projectId) {
        this(enabled, projectId, new JdkTransport());
    }

    FirebaseAdminGateway(boolean enabled, String projectId, Transport transport) {
        this.enabled = enabled;
        this.projectId = projectId;
        this.transport = transport;
    }

    @Override
    public List<AdminUser> listUsers() {
        List<AdminUser> users = new ArrayList<>();
        String pageToken = null;
        do {
            String query = "/accounts:batchGet?maxResults=500"
                    + (pageToken == null ? "" : "&nextPageToken=" + URLEncoder.encode(pageToken, StandardCharsets.UTF_8));
            JsonNode reply = call("GET", query, null);
            for (JsonNode user : reply.path("users")) {
                if (user.hasNonNull("email")) {
                    users.add(toAdminUser(user));
                }
            }
            pageToken = reply.hasNonNull("nextPageToken") ? reply.get("nextPageToken").asText() : null;
        } while (pageToken != null);
        users.sort(Comparator.comparing(AdminUser::email));
        return users;
    }

    @Override
    public Optional<AdminUser> findByEmail(String email) {
        JsonNode user = lookup(email);
        return user == null ? Optional.empty() : Optional.of(toAdminUser(user));
    }

    @Override
    public AdminUser createUser(String email, String password, String role) {
        ObjectNode request = JSON.createObjectNode();
        request.put("email", email);
        request.put("password", password);
        request.put("emailVerified", false);
        request.put("disabled", false);
        JsonNode created = call("POST", "/accounts", request.toString());
        String uid = created.path("localId").asText();
        updateClaims(uid, Map.of("roles", List.of(role)));
        return toAdminUser(lookupById(uid));
    }

    @Override
    public AdminUser setRole(String email, String role) {
        JsonNode user = lookup(email);
        if (user == null) {
            throw new AdminException(AdminException.Kind.NOT_FOUND, "找不到這個帳號。");
        }
        Map<String, Object> claims = new HashMap<>(parseClaims(user));
        claims.put("roles", List.of(role));
        String uid = user.path("localId").asText();
        updateClaims(uid, claims);
        return toAdminUser(lookupById(uid));
    }

    private JsonNode lookup(String email) {
        ObjectNode request = JSON.createObjectNode();
        request.putArray("email").add(email);
        JsonNode users = call("POST", "/accounts:lookup", request.toString()).path("users");
        return users.isArray() && !users.isEmpty() ? users.get(0) : null;
    }

    private JsonNode lookupById(String uid) {
        ObjectNode request = JSON.createObjectNode();
        request.putArray("localId").add(uid);
        JsonNode users = call("POST", "/accounts:lookup", request.toString()).path("users");
        if (!users.isArray() || users.isEmpty()) {
            throw new AdminException(AdminException.Kind.UNAVAILABLE, "帳號已建立，但讀回資料失敗，請重新整理。");
        }
        return users.get(0);
    }

    private void updateClaims(String uid, Map<String, Object> claims) {
        ObjectNode request = JSON.createObjectNode();
        request.put("localId", uid);
        try {
            request.put("customAttributes", JSON.writeValueAsString(claims));
        } catch (IOException exception) {
            throw new AdminException(AdminException.Kind.INVALID, "角色資料格式錯誤。", exception);
        }
        call("POST", "/accounts:update", request.toString());
    }

    /** 呼叫 Identity Toolkit；非 2xx 時轉成 {@link AdminException}。 */
    private JsonNode call(String method, String path, String body) {
        String token = accessToken();
        Map<String, String> headers = new HashMap<>();
        headers.put("Authorization", "Bearer " + token);
        headers.put("Content-Type", "application/json");
        headers.put("x-goog-user-project", quotaProject == null ? projectId : quotaProject);
        Reply reply;
        try {
            reply = transport.send(method, BASE + projectId + path, headers, body);
        } catch (IOException exception) {
            log.warn("Firebase REST 連線失敗：{}", exception.getMessage(), exception);
            throw new AdminException(AdminException.Kind.UNAVAILABLE,
                    describeFailure(null, exception.getClass().getSimpleName() + ": " + exception.getMessage(), null),
                    exception);
        }
        JsonNode json = parse(reply.body());
        if (reply.status() / 100 != 2) {
            String message = json.path("error").path("message").asText(reply.body());
            if (message.startsWith("EMAIL_EXISTS")) {
                throw new AdminException(AdminException.Kind.CONFLICT, "這個 Email 已經有帳號了。");
            }
            if (message.startsWith("WEAK_PASSWORD") || message.startsWith("INVALID_EMAIL")) {
                throw new AdminException(AdminException.Kind.INVALID, "Firebase 拒絕這組 Email 或密碼：" + message);
            }
            log.warn("Firebase REST 失敗：HTTP {} {}", reply.status(), reply.body());
            throw new AdminException(AdminException.Kind.UNAVAILABLE,
                    describeFailure("HTTP " + reply.status(), message, json.path("error").path("status").asText(null)));
        }
        return json;
    }

    private static JsonNode parse(String body) {
        try {
            return body == null || body.isBlank() ? JSON.createObjectNode() : JSON.readTree(body);
        } catch (IOException exception) {
            return JSON.createObjectNode();
        }
    }

    // ---- 取得 access token (不經過 google-http-client) ----

    private synchronized String accessToken() {
        if (!enabled) {
            throw new AdminException(AdminException.Kind.UNAVAILABLE,
                    "後台管理尚未啟用：請設定 app.admin.enabled=true（環境變數 APP_ADMIN_ENABLED=true）並重啟後端。");
        }
        if (cachedToken != null && Instant.now().isBefore(tokenExpiry.minusSeconds(60))) {
            return cachedToken;
        }
        try {
            Path file = credentialsFile();
            JsonNode credentials = file == null ? null : JSON.readTree(Files.readString(file));
            if (credentials != null && "authorized_user".equals(credentials.path("type").asText())) {
                quotaProject = credentials.hasNonNull("quota_project_id")
                        ? credentials.get("quota_project_id").asText() : null;
                refreshUserToken(credentials);
            } else {
                GoogleCredentials library = GoogleCredentials.getApplicationDefault().createScoped(SCOPE);
                library.refreshIfExpired();
                cachedToken = library.getAccessToken().getTokenValue();
                tokenExpiry = library.getAccessToken().getExpirationTime().toInstant();
            }
            return cachedToken;
        } catch (IOException | RuntimeException exception) {
            log.warn("取得 Google 存取權杖失敗：{}", exception.getMessage(), exception);
            throw new AdminException(AdminException.Kind.UNAVAILABLE,
                    "無法取得 Google 認證（" + exception.getClass().getSimpleName() + "：" + exception.getMessage()
                            + "）。建議：" + hintFor(String.valueOf(exception.getMessage()).toLowerCase(Locale.ROOT)),
                    exception);
        }
    }

    private void refreshUserToken(JsonNode credentials) throws IOException {
        String form = "grant_type=refresh_token"
                + "&client_id=" + enc(credentials.path("client_id").asText())
                + "&client_secret=" + enc(credentials.path("client_secret").asText())
                + "&refresh_token=" + enc(credentials.path("refresh_token").asText());
        Reply reply = transport.send("POST", TOKEN_URL,
                Map.of("Content-Type", "application/x-www-form-urlencoded"), form);
        JsonNode json = parse(reply.body());
        if (reply.status() / 100 != 2 || !json.hasNonNull("access_token")) {
            throw new IOException("Google 拒絕更新權杖（HTTP " + reply.status() + "）："
                    + json.path("error").asText("") + " " + json.path("error_description").asText(""));
        }
        cachedToken = json.get("access_token").asText();
        tokenExpiry = Instant.now().plusSeconds(json.path("expires_in").asLong(3600));
    }

    private static Path credentialsFile() {
        String explicit = System.getenv("GOOGLE_APPLICATION_CREDENTIALS");
        if (explicit != null && !explicit.isBlank()) {
            return Path.of(explicit);
        }
        String appData = System.getenv("APPDATA");
        Path candidate = appData != null && !appData.isBlank()
                ? Path.of(appData, "gcloud", "application_default_credentials.json")
                : Path.of(System.getProperty("user.home"), ".config", "gcloud", "application_default_credentials.json");
        return Files.isRegularFile(candidate) ? candidate : null;
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** 以 JDK HttpClient 送出請求 (HTTP/1.1、不要求壓縮)。 */
    private static final class JdkTransport implements Transport {
        private final HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        @Override
        public Reply send(String method, String url, Map<String, String> headers, String body) throws IOException {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30));
            headers.forEach(builder::header);
            builder.method(method, body == null
                    ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            try {
                HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
                return new Reply(response.statusCode(), response.body());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException("連線被中斷", exception);
            }
        }
    }

    /**
     * 給管理者看的失敗說明：Firebase 的錯誤代碼與訊息 (管理者才看得到這個端點，不含密碼或金鑰)，
     * 加上依訊息內容判斷的處理建議。
     */
    static String describeFailure(String code, String message, String rootCause) {
        String detail = firstNonBlank(message, rootCause);
        String all = ((message == null ? "" : message) + " " + (rootCause == null ? "" : rootCause))
                .toLowerCase(Locale.ROOT);
        StringBuilder text = new StringBuilder("Firebase 管理服務呼叫失敗");
        if (code != null && !code.isBlank()) {
            text.append("（錯誤代碼 ").append(code).append("）");
        }
        if (detail != null) {
            text.append("：").append(detail.length() > 300 ? detail.substring(0, 300) + "…" : detail);
        }
        text.append("。建議：").append(hintFor(all));
        return text.toString();
    }

    static String hintFor(String lowerCaseMessage) {
        String text = lowerCaseMessage == null ? "" : lowerCaseMessage;
        if (text.contains("service_disabled") || text.contains("has not been used") || text.contains("is disabled")) {
            return "對應專案尚未啟用 Identity Toolkit API，請執行 gcloud services enable "
                    + "identitytoolkit.googleapis.com --project=<Firebase 專案 ID>，等幾分鐘再重試。";
        }
        if (text.contains("quota") || text.contains("user_project_denied") || text.contains("serviceusage")) {
            return "quota project 設定不正確，請執行 gcloud auth application-default set-quota-project "
                    + "<Firebase 專案 ID>（帳號需有 Service Usage Consumer 權限），然後重啟後端。";
        }
        if (text.contains("invalid_grant") || text.contains("reauth") || text.contains("expired")
                || text.contains("could not load the default credentials")) {
            return "gcloud 登入可能過期或不存在，請重新執行 gcloud auth application-default login，然後重啟後端。";
        }
        if (text.contains("permission") || text.contains("403") || text.contains("forbidden")
                || text.contains("insufficient")) {
            return "目前 gcloud 登入的帳號沒有這個 Firebase 專案的 Authentication 權限"
                    + "（需要 Firebase Authentication Admin），請改用有權限的帳號登入 gcloud 或請專案擁有者授權。";
        }
        if (text.contains("unauthenticated") || text.contains("401") || text.contains("invalid authentication")) {
            return "認證被拒絕：請重新執行 gcloud auth application-default login 並重啟後端；"
                    + "若仍失敗，可能是使用者憑證不被此 API 接受，需改用服務帳戶。";
        }
        return "請確認 gcloud 登入、專案 ID 與 Authentication 權限（詳見後端日誌）。";
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        return second != null && !second.isBlank() ? second : null;
    }

    private static Map<String, Object> parseClaims(JsonNode user) {
        String raw = user.path("customAttributes").asText("");
        if (raw.isBlank()) {
            return Map.of();
        }
        try {
            return JSON.readValue(raw, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { });
        } catch (IOException exception) {
            return Map.of();
        }
    }

    static AdminUser toAdminUser(JsonNode user) {
        List<String> roles = new ArrayList<>();
        JsonNode rolesNode = JSON.valueToTree(parseClaims(user)).path("roles");
        if (rolesNode instanceof ArrayNode array) {
            array.forEach(value -> roles.add(value.asText().toUpperCase(Locale.ROOT)));
        }
        return new AdminUser(
                user.path("email").asText("").toLowerCase(Locale.ROOT),
                roles,
                user.path("disabled").asBoolean(false),
                millis(user.path("createdAt").asText("")),
                millis(user.path("lastLoginAt").asText("")));
    }

    private static String millis(String value) {
        try {
            long parsed = Long.parseLong(value);
            return parsed > 0 ? Instant.ofEpochMilli(parsed).toString() : null;
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}
