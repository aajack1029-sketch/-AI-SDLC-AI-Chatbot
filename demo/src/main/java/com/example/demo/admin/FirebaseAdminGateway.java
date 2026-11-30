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
            log.warn("Firebase Admin 初始化失敗：{}", exception.getMessage());
            throw new AdminException(AdminException.Kind.UNAVAILABLE,
                    "無法連線 Firebase 管理服務：請在後端所在的電腦執行 gcloud auth application-default login，"
                            + "並確認該帳號有 Firebase Authentication Admin 權限。", exception);
        }
    }

    private static AdminException unavailable(FirebaseAuthException exception) {
        log.warn("Firebase Admin 呼叫失敗：{} ({})", exception.getMessage(), exception.getAuthErrorCode());
        return new AdminException(AdminException.Kind.UNAVAILABLE,
                "Firebase 管理服務呼叫失敗，請確認認證與權限（詳見後端日誌）。", exception);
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
