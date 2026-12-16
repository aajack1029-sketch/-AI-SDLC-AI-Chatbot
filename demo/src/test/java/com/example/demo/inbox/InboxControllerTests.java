package com.example.demo.inbox;

import com.example.demo.report.AuthorResolver;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class InboxControllerTests {

    private final InboxService inboxService = mock(InboxService.class);
    private final AuthorResolver authorResolver = mock(AuthorResolver.class);

    private MockMvc mvc(String role) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject("uid-1")
                .claim("email", "dev@example.com")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
        return MockMvcBuilders.standaloneSetup(new InboxController(inboxService, authorResolver))
                .defaultRequest(get("/").principal(new JwtAuthenticationToken(
                        jwt, List.of(new SimpleGrantedAuthority(role)))))
                .build();
    }

    @Test
    void managerGetsTheManagerInbox() throws Exception {
        when(inboxService.forManager()).thenReturn(new InboxService.Inbox("MANAGER", 1, List.of(
                new InboxService.Item(InboxService.ALERT, "停滯提醒：林小華｜任務", "已停滯約 9 天", "去確認"))));

        mvc("ROLE_MANAGER").perform(get("/api/v1/inbox"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("MANAGER"))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].type").value("ALERT"));

        verify(inboxService).forManager();
        verifyNoMoreInteractions(inboxService);
    }

    @Test
    void developerInboxUsesTheirOwnAuthorAndEmail() throws Exception {
        when(authorResolver.resolve(any())).thenReturn(Optional.of("林小華"));
        when(authorResolver.resolveEmail(any())).thenReturn(Optional.of("dev@example.com"));
        when(inboxService.forDeveloper(org.mockito.ArgumentMatchers.eq("林小華"),
                org.mockito.ArgumentMatchers.eq("dev@example.com"), any()))
                .thenReturn(new InboxService.Inbox("DEVELOPER", 0, List.of()));

        mvc("ROLE_DEVELOPER").perform(get("/api/v1/inbox"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("DEVELOPER"))
                .andExpect(jsonPath("$.items").isEmpty());
    }
}
