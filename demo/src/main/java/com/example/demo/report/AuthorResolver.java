package com.example.demo.report;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;

/** 由登入者的 Firebase email 找出對應的日報作者姓名。找不到對應時回傳空值。 */
@Component
public class AuthorResolver {

    private final UserAuthorRepository repository;

    public AuthorResolver(UserAuthorRepository repository) {
        this.repository = repository;
    }

    public Optional<String> resolve(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            return Optional.empty();
        }
        String uid = jwt.getSubject();
        Optional<String> author = repository.findAuthorByUid(uid);
        if (author.isPresent()) {
            return author;
        }
        String email = jwt.getClaimAsString("email");
        if (repository.hasUidForEmail(email)) {
            return Optional.empty();
        }
        return repository.findAuthor(email);
    }

    /** 登入者的 Firebase email (已轉小寫)；沒有 email claim 時回傳空值。 */
    public Optional<String> resolveEmail(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            return Optional.empty();
        }
        String email = jwt.getClaimAsString("email");
        return email == null || email.isBlank()
                ? Optional.empty()
                : Optional.of(email.trim().toLowerCase(Locale.ROOT));
    }

    /** Authenticated Firebase UID (JWT subject), used as the delegation identity. */
    public Optional<String> resolveUid(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            return Optional.empty();
        }
        String uid = jwt.getSubject();
        return uid == null || uid.isBlank() ? Optional.empty() : Optional.of(uid);
    }
}
