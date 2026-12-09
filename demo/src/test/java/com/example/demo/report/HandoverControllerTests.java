package com.example.demo.report;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HandoverControllerTests {

    @Test
    void passesVerifiedDelegateIdentityToTheAuditedServiceForDelegatedReads() {
        Authentication authentication = mock(Authentication.class);
        when(authentication.isAuthenticated()).thenReturn(true);
        when(authentication.getAuthorities()).thenAnswer(invocation ->
                List.of(new SimpleGrantedAuthority("ROLE_DEVELOPER")));
        AuthorResolver authorResolver = mock(AuthorResolver.class);
        when(authorResolver.resolve(authentication)).thenReturn(Optional.of("代理人"));
        when(authorResolver.resolveUid(authentication)).thenReturn(Optional.of("firebase-uid"));
        when(authorResolver.resolveEmail(authentication)).thenReturn(Optional.of("delegate@example.com"));
        HandoverService handoverService = mock(HandoverService.class);
        HandoverView expected = new DelegatedHandoverSummary(List.of());
        when(handoverService.summarizeForRequester(
                eq("DEVELOPER"), eq("firebase-uid"), eq("delegate@example.com"),
                eq("代理人"), eq("陳大明"), isNull(), isNull(),
                eq(HandoverService.SortBy.PRIORITY), isNull(), eq("PRJ-01")))
                .thenReturn(expected);
        HandoverController controller = new HandoverController(handoverService, authorResolver);

        var response = controller.summary("陳大明", null, null, "priority", "PRJ-01", authentication);

        assertThat(response.getBody()).isSameAs(expected);
        verify(handoverService).summarizeForRequester(
                eq("DEVELOPER"), eq("firebase-uid"), eq("delegate@example.com"),
                eq("代理人"), eq("陳大明"), isNull(), isNull(),
                eq(HandoverService.SortBy.PRIORITY), isNull(), eq("PRJ-01"));
    }

    @Test
    void revokeEndpointUsesTheAuthenticatedAuthorsIdentity() {
        Authentication authentication = mock(Authentication.class);
        when(authentication.isAuthenticated()).thenReturn(true);
        when(authentication.getAuthorities()).thenAnswer(invocation ->
                List.of(new SimpleGrantedAuthority("ROLE_DEVELOPER")));
        AuthorResolver authorResolver = mock(AuthorResolver.class);
        when(authorResolver.resolve(authentication)).thenReturn(Optional.of("委託人"));
        HandoverService handoverService = mock(HandoverService.class);
        when(handoverService.revokeDelegation("委託人", 12L)).thenReturn(true);
        HandoverController controller = new HandoverController(handoverService, authorResolver);

        var response = controller.revokeDelegation(12L, authentication);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getBody()).isEqualTo(new HandoverController.RevokeResult(true));
        verify(handoverService).revokeDelegation("委託人", 12L);
    }
}
