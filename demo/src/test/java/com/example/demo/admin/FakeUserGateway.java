package com.example.demo.admin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 測試用的記憶體版 Firebase 使用者管理 (不連外部服務)。 */
class FakeUserGateway implements FirebaseUserGateway {

    final Map<String, AdminUser> users = new LinkedHashMap<>();
    int createCalls;
    int roleCalls;

    void seed(String email, String... roles) {
        users.put(email, new AdminUser(email, List.of(roles), false, "2026-11-01T00:00:00Z", null));
    }

    @Override
    public List<AdminUser> listUsers() {
        return users.values().stream().sorted(Comparator.comparing(AdminUser::email)).toList();
    }

    @Override
    public Optional<AdminUser> findByEmail(String email) {
        return Optional.ofNullable(users.get(email));
    }

    @Override
    public AdminUser createUser(String email, String password, String role) {
        createCalls++;
        if (users.containsKey(email)) {
            throw new AdminException(AdminException.Kind.CONFLICT, "這個 Email 已經有帳號了。");
        }
        AdminUser created = new AdminUser(email, new ArrayList<>(List.of(role)), false, "2026-11-30T00:00:00Z", null);
        users.put(email, created);
        return created;
    }

    @Override
    public AdminUser setRole(String email, String role) {
        roleCalls++;
        AdminUser current = users.get(email);
        if (current == null) {
            throw new AdminException(AdminException.Kind.NOT_FOUND, "找不到這個帳號。");
        }
        AdminUser updated = new AdminUser(email, List.of(role), current.disabled(), current.createdAt(),
                current.lastSignInAt());
        users.put(email, updated);
        return updated;
    }
}
