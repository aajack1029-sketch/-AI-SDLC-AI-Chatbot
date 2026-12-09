package com.example.demo.analytics;

import com.example.demo.ChatStatus;
import com.example.demo.report.AuthorResolver;
import com.example.demo.security.CurrentUserIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** 停滯任務 API：員工只看自己，主管可看全部或指定同仁。 */
@RestController
@RequestMapping("/api/v1/analytics")
public class StagnationController {

    private static final Logger LOG = LoggerFactory.getLogger(StagnationController.class);

    public record ErrorBody(ChatStatus status, String error) {}

    private final StagnationService stagnationService;
    private final AuthorResolver authorResolver;

    public StagnationController(StagnationService stagnationService, AuthorResolver authorResolver) {
        this.stagnationService = stagnationService;
        this.authorResolver = authorResolver;
    }

    @GetMapping(value = "/stagnation", produces = "application/json;charset=UTF-8")
    public ResponseEntity<?> stagnation(
            @RequestParam(required = false) String author,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            Authentication authentication) {
        CurrentUserIdentity user = CurrentUserIdentity.from(authentication);
        user.log(LOG);
        try {
            return ResponseEntity.ok(stagnationService.detect(
                    user.role(),
                    authorResolver.resolve(authentication).orElse(null), author, asOf));
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest()
                    .body(new ErrorBody(ChatStatus.VALIDATION_ERROR, exception.getMessage()));
        }
    }
}
