package com.example.demo.inbox;

import com.example.demo.report.AuthorResolver;
import com.example.demo.security.CurrentUserIdentity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.LocalDate;

/** 待辦中心 API：主管與員工看到各自需要處理的事 (只讀取，不改資料)。 */
@RestController
@RequestMapping("/api/v1/inbox")
public class InboxController {

    private final InboxService inboxService;
    private final AuthorResolver authorResolver;
    private final Clock clock = Clock.systemDefaultZone();

    public InboxController(InboxService inboxService, AuthorResolver authorResolver) {
        this.inboxService = inboxService;
        this.authorResolver = authorResolver;
    }

    @GetMapping(produces = "application/json;charset=UTF-8")
    public InboxService.Inbox inbox(Authentication authentication) {
        CurrentUserIdentity user = CurrentUserIdentity.from(authentication);
        if ("MANAGER".equals(user.role())) {
            return inboxService.forManager();
        }
        return inboxService.forDeveloper(
                authorResolver.resolve(authentication).orElse(null),
                authorResolver.resolveEmail(authentication).orElse(null),
                LocalDate.now(clock));
    }
}
