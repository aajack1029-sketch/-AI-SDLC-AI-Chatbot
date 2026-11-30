package com.example.demo.actions;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

/** 由已驗證的登入資訊判斷角色 (只分 MANAGER 與 DEVELOPER；沒有登入為 UNKNOWN)。 */
final class ActionActor {

    private ActionActor() {}

    static String role(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return "UNKNOWN";
        }
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_MANAGER"::equals) ? "MANAGER" : "DEVELOPER";
    }
}
