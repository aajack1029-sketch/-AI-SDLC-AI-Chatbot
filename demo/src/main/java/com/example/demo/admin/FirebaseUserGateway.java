package com.example.demo.admin;

import java.util.List;
import java.util.Optional;

/** 後台管理對 Firebase Authentication 的操作 (Step 5f)。實作端負責把外部錯誤轉成 {@link AdminException}。 */
public interface FirebaseUserGateway {

    /** 所有使用者 (依 email 排序)。 */
    List<AdminUser> listUsers();

    Optional<AdminUser> findByEmail(String email);

    /** 建立 Email／密碼帳號並指派單一角色；email 已存在時丟出 CONFLICT。 */
    AdminUser createUser(String email, String password, String role);

    /** 把使用者的 roles claim 換成單一角色 (保留其他 claim)；找不到時丟出 NOT_FOUND。 */
    AdminUser setRole(String email, String role);
}
