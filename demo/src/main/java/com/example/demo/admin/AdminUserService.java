package com.example.demo.admin;

import com.example.demo.actions.ActionLogRepository;
import com.example.demo.report.UserAuthorRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 後台使用者管理 (Step 5f)：建立帳號、變更角色。規則：
 * 角色只能是 DEVELOPER／MANAGER／ADMIN；不能變更自己的角色 (避免把自己鎖在後台外)；
 * 初始密碼至少 8 碼，只送給 Firebase，不寫入資料庫、日誌或操作紀錄；每次建立與變更都寫進操作紀錄。
 */
@Service
public class AdminUserService {

    public static final Set<String> ROLES = Set.of("DEVELOPER", "MANAGER", "ADMIN");
    static final String ACTION_CREATE = "ADMIN_USER_CREATE";
    static final String ACTION_ROLE = "ADMIN_ROLE_CHANGE";
    static final int MIN_PASSWORD = 8;
    static final int MAX_PASSWORD = 128;
    static final int MAX_AUTHOR = 100;
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Logger LOG = LoggerFactory.getLogger(AdminUserService.class);

    private final FirebaseUserGateway gateway;
    private final UserAuthorRepository authors;
    private final ActionLogRepository log;
    private final Clock clock;

    @Autowired
    public AdminUserService(FirebaseUserGateway gateway, UserAuthorRepository authors, ActionLogRepository log) {
        this(gateway, authors, log, Clock.systemDefaultZone());
    }

    AdminUserService(FirebaseUserGateway gateway, UserAuthorRepository authors, ActionLogRepository log,
                     Clock clock) {
        this.gateway = gateway;
        this.authors = authors;
        this.log = log;
        this.clock = clock;
    }

    public List<AdminUser> list() {
        return gateway.listUsers();
    }

    /** Ensure a provisioned account has exactly the requested Firebase role, preserving other claims. */
    public AdminUser ensureRole(String email, String role) {
        String normalizedEmail = normalizeEmail(email);
        String normalizedRole = normalizeRole(role);
        AdminUser current = gateway.findByEmail(normalizedEmail)
                .orElseThrow(() -> new AdminException(AdminException.Kind.NOT_FOUND, "找不到這個帳號。"));
        return current.roles().equals(List.of(normalizedRole))
                ? current
                : gateway.setRole(normalizedEmail, normalizedRole);
    }

    /** 這位管理者自己做過的後台操作 (新的在前)；看不到其他人的操作紀錄。 */
    public List<ActionLogRepository.Entry> history(String actorEmail, int limit) {
        if (!StringUtils.hasText(actorEmail)) {
            return List.of();
        }
        return log.list(actorEmail, Math.max(1, Math.min(50, limit)));
    }

    /**
     * @param authorName 選填：這個帳號對應的日報作者姓名 (員工與主管需要，才看得到自己的日報)；後台管理者不能填
     */
    public AdminUser create(String actorEmail, String email, String password, String role, String authorName) {
        String normalizedEmail = normalizeEmail(email);
        String normalizedRole = normalizeRole(role);
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
            throw new AdminException(AdminException.Kind.INVALID,
                    "初始密碼長度需介於 %d 到 %d 個字元。".formatted(MIN_PASSWORD, MAX_PASSWORD));
        }
        String author = StringUtils.hasText(authorName) ? authorName.trim() : null;
        if (author != null && author.length() > MAX_AUTHOR) {
            throw new AdminException(AdminException.Kind.INVALID, "日報作者姓名太長。");
        }
        if (author != null && "ADMIN".equals(normalizedRole)) {
            throw new AdminException(AdminException.Kind.INVALID, "後台管理者不需要對應日報作者姓名。");
        }

        AdminUser created = gateway.createUser(normalizedEmail, password, normalizedRole);
        if (author != null) {
            authors.save(normalizedEmail, author);
        }
        record(actorEmail, ACTION_CREATE, "建立帳號 %s（角色 %s%s）".formatted(normalizedEmail, normalizedRole,
                author == null ? "" : "，日報作者 " + author), "已建立");
        return created;
    }

    public AdminUser changeRole(String actorEmail, String email, String role) {
        String normalizedEmail = normalizeEmail(email);
        String normalizedRole = normalizeRole(role);
        if (normalizedEmail.equals(actorEmail == null ? null : actorEmail.trim().toLowerCase(Locale.ROOT))) {
            throw new AdminException(AdminException.Kind.FORBIDDEN,
                    "不能變更自己的角色（避免把自己鎖在後台外），請另一位管理者操作。");
        }
        AdminUser current = gateway.findByEmail(normalizedEmail)
                .orElseThrow(() -> new AdminException(AdminException.Kind.NOT_FOUND, "找不到這個帳號。"));
        if (current.roles().equals(List.of(normalizedRole))) {
            throw new AdminException(AdminException.Kind.INVALID, "這個帳號目前已經是 " + normalizedRole + "。");
        }
        AdminUser updated = gateway.setRole(normalizedEmail, normalizedRole);
        record(actorEmail, ACTION_ROLE, "變更 %s 的角色：%s → %s".formatted(normalizedEmail,
                current.roles().isEmpty() ? "（無）" : String.join(",", current.roles()), normalizedRole),
                "對方需重新登入才會生效");
        return updated;
    }

    private static String normalizeEmail(String email) {
        String normalized = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(normalized).matches()) {
            throw new AdminException(AdminException.Kind.INVALID, "請輸入有效的 Email。");
        }
        return normalized;
    }

    private static String normalizeRole(String role) {
        String normalized = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        if (!ROLES.contains(normalized)) {
            throw new AdminException(AdminException.Kind.INVALID, "角色只能是 DEVELOPER、MANAGER 或 ADMIN。");
        }
        return normalized;
    }

    private void record(String actorEmail, String type, String summary, String result) {
        if (!StringUtils.hasText(actorEmail)) {
            return;
        }
        try {
            log.recordDone(actorEmail, "ADMIN", type, summary, ActionLogRepository.EXECUTED, result,
                    LocalDateTime.now(clock));
        } catch (RuntimeException exception) {
            LOG.warn("寫入操作稽核紀錄失敗", exception);
        }
    }
}
