package com.example.demo.security;

import org.slf4j.Logger;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/** Identity and least-privilege role derived from the verified Spring Security authentication. */
public record CurrentUserIdentity(String uid, String role) {

    public static CurrentUserIdentity from(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("An authenticated user is required.");
        }

        String uid = authentication.getPrincipal() instanceof Jwt jwt
                ? jwt.getSubject()
                : authentication.getName();
        boolean manager = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_MANAGER"::equals);
        boolean developer = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_DEVELOPER"::equals);
        if (uid == null || uid.isBlank()) {
            throw new AccessDeniedException("An authenticated Firebase UID is required.");
        }
        if (manager) {
            return new CurrentUserIdentity(uid, "MANAGER");
        }
        if (developer) {
            return new CurrentUserIdentity(uid, "DEVELOPER");
        }
        throw new AccessDeniedException("A DEVELOPER or MANAGER role is required.");
    }

    public void log(Logger logger) {
        logger.info("Resolved authenticated identity uid={} role={}", uid, role);
    }
}
