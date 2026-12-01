package com.example.demo.admin;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.AuthErrorCode;
import com.google.firebase.auth.ExportedUserRecord;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.UserRecord;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 用 Firebase Admin SDK 管理使用者 (Step 5f)。認證使用本機的 Google Application Default Credentials
 * (和 {@code scripts/firebase-admin} 相同：先 {@code gcloud auth application-default login})，不需要也不儲存金鑰檔。
 * 預設關閉 ({@code app.admin.enabled=false})；關閉或認證失敗時回報「尚未啟用」，不影響其他功能。
 */
@Slf4j
@Component
public class FirebaseAdminGateway implements FirebaseUserGateway {

    private static final String APP_NAME = "admin-user-management";

    private final boolean enabled;
    private final String projectId;
    private volatile FirebaseAuth auth;

    public FirebaseAdminGateway(
            @Value("${app.admin.enabled:false}") boolean enabled,
            @Value("${app.security.jwt.audience}") String projectId) {
        this.enabled = enabled;
        this.projectId = projectId;
    }

    @Override
    public List<AdminUser> listUsers() {
        FirebaseAuth firebase = firebase();
        try {
            List<AdminUser> users = new ArrayList<>();
            for (ExportedUserRecord record : firebase.listUsers(null).iterateAll()) {
                if (record.getEmail() != null) {
                    users.add(toAdminUser(record));
                }
            }
            users.sort(Comparator.comparing(AdminUser::email));
            return users;
        } catch (FirebaseAuthException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public Optional<AdminUser> findByEmail(String email) {
        FirebaseAuth firebase = firebase();
        try {
            return Optional.of(toAdminUser(firebase.getUserByEmail(email)));
        } catch (FirebaseAuthException exception) {
            if (exception.getAuthErrorCode() == AuthErrorCode.USER_NOT_FOUND) {
                return Optional.empty();
            }
            throw unavailable(exception);
        }
    }

    @Override
    public AdminUser createUser(String email, String password, String role) {
        FirebaseAuth firebase = firebase();
        try {
            UserRecord created = firebase.createUser(new UserRecord.CreateRequest()
                    .setEmail(email)
                    .setPassword(password)
                    .setEmailVerified(false)
                    .setDisabled(false));
            firebase.setCustomUserClaims(created.getUid(), Map.of("roles", List.of(role)));
            return toAdminUser(firebase.getUser(created.getUid()));
        } catch (FirebaseAuthException exception) {
            if (exception.getAuthErrorCode() == AuthErrorCode.EMAIL_ALREADY_EXISTS) {
                throw new AdminException(AdminException.Kind.CONFLICT, "這個 Email 已經有帳號了。", exception);
            }
            throw unavailable(exception);
        }
    }

    @Override
    public AdminUser setRole(String email, String role) {
        FirebaseAuth firebase = firebase();
        try {
            UserRecord user = firebase.getUserByEmail(email);
            Map<String, Object> claims = new HashMap<>();
            if (user.getCustomClaims() != null) {
                claims.putAll(user.getCustomClaims());
            }
            claims.put("roles", List.of(role));
            firebase.setCustomUserClaims(user.getUid(), claims);
            return toAdminUser(firebase.getUser(user.getUid()));
        } catch (FirebaseAuthException exception) {
            if (exception.getAuthErrorCode() == AuthErrorCode.USER_NOT_FOUND) {
                throw new AdminException(AdminException.Kind.NOT_FOUND, "找不到這個帳號。", exception);
            }
            throw unavailable(exception);
        }
    }

    private FirebaseAuth firebase() {
        if (!enabled) {
            throw new AdminException(AdminException.Kind.UNAVAILABLE,
                    "後台管理尚未啟用：請設定 app.admin.enabled=true（環境變數 APP_ADMIN_ENABLED=true）並重啟後端。");
        }
        FirebaseAuth current = auth;
        if (current == null) {
            synchronized (this) {
                if (auth == null) {
                    auth = initialize();
                }
                current = auth;
            }
        }
        return current;
    }

    private FirebaseAuth initialize() {
        try {
            FirebaseOptions options = FirebaseOptions.builder()
                    .setCredentials(GoogleCredentials.getApplicationDefault())
                    .setProjectId(projectId)
                    .build();
            FirebaseApp app = FirebaseApp.getApps().stream()
                    .filter(existing -> APP_NAME.equals(existing.getName())).findFirst()
                    .orElseGet(() -> FirebaseApp.initializeApp(options, APP_NAME));
            return FirebaseAuth.getInstance(app);
        } catch (IOException | RuntimeException exception) {
            log.warn("Firebase Admin 初始化失敗：{}", exception.getMessage(), exception);
            throw new AdminException(AdminException.Kind.UNAVAILABLE,
                    "無法初始化 Firebase 管理服務（" + exception.getClass().getSimpleName() + "："
                            + exception.getMessage() + "）。建議：" + hintFor(
                                    String.valueOf(exception.getMessage()).toLowerCase(Locale.ROOT)), exception);
        }
    }

    private static AdminException unavailable(FirebaseAuthException exception) {
        log.warn("Firebase Admin 呼叫失敗：{} ({})", exception.getMessage(), exception.getAuthErrorCode(), exception);
        return new AdminException(AdminException.Kind.UNAVAILABLE,
                describeFailure(exception.getAuthErrorCode() == null ? null : exception.getAuthErrorCode().name(),
                        exception.getMessage(), rootMessage(exception)), exception);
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

    private static String rootMessage(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root == throwable ? null : root.getClass().getSimpleName() + ": " + root.getMessage();
    }

    private static AdminUser toAdminUser(UserRecord record) {
        List<String> roles = List.of();
        Map<String, Object> claims = record.getCustomClaims();
        if (claims != null && claims.get("roles") instanceof List<?> list) {
            roles = list.stream().map(String::valueOf).map(value -> value.toUpperCase(Locale.ROOT)).toList();
        }
        long created = record.getUserMetadata().getCreationTimestamp();
        long lastSignIn = record.getUserMetadata().getLastSignInTimestamp();
        return new AdminUser(
                record.getEmail() == null ? null : record.getEmail().toLowerCase(Locale.ROOT),
                roles,
                record.isDisabled(),
                created > 0 ? Instant.ofEpochMilli(created).toString() : null,
                lastSignIn > 0 ? Instant.ofEpochMilli(lastSignIn).toString() : null);
    }
}
