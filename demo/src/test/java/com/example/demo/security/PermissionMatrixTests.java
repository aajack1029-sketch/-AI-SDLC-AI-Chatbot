package com.example.demo.security;

import com.example.demo.SecurityConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 權限矩陣 (Step 5g)：用真正的 SecurityConfig 驗證「每個 /api/v1/** 區段 × 每種角色」的存取結果。
 * 控制器換成一個永遠回 200 的替身，所以這裡只驗證安全規則，不驗證業務邏輯。
 */
@SpringJUnitWebConfig(classes = {SecurityConfig.class, PermissionMatrixTests.Stub.class})
@TestPropertySource(properties = {
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://securetoken.google.com/test-project",
        "app.security.jwt.jwk-set-uri=https://example.invalid/jwks",
        "app.security.jwt.audience=test-project"
})
class PermissionMatrixTests {

    private static final List<String> STAFF_AREAS = List.of(
            "chat", "reports", "handover", "onboarding", "analytics", "alerts", "actions", "inbox");

    @Configuration
    @EnableWebMvc
    static class Stub {
        @RestController
        static class Any {
            @RequestMapping("/api/v1/**")
            String ok() {
                return "ok";
            }
        }
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private Converter<Jwt, AbstractAuthenticationToken> converter;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private static RequestPostProcessor as(String... roles) {
        return jwt().authorities(java.util.Arrays.stream(roles)
                .map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role)).toList());
    }

    @Test
    void staffAreasRequireStaffRolesAndNeverAdmitAdmin() throws Exception {
        for (String area : STAFF_AREAS) {
            String url = "/api/v1/" + area + "/x";
            mvc.perform(get(url)).andExpect(status().isUnauthorized());
            mvc.perform(get(url).with(as("DEVELOPER"))).andExpect(status().isOk());
            mvc.perform(post(url).with(as("MANAGER"))).andExpect(status().isOk());
            mvc.perform(get(url).with(as("ADMIN"))).andExpect(status().isForbidden());
            mvc.perform(get(url).with(as())).andExpect(status().isForbidden());
            mvc.perform(get(url).with(as("SOMETHING_ELSE"))).andExpect(status().isForbidden());
        }
    }

    @Test
    void monitoringAreaIsOpenToManagersOnly() throws Exception {
        String url = "/api/v1/monitoring/summary";

        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get(url).with(as("MANAGER"))).andExpect(status().isOk());
        mvc.perform(get(url).with(as("DEVELOPER"))).andExpect(status().isForbidden());
        mvc.perform(get(url).with(as("ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(get(url).with(as())).andExpect(status().isForbidden());
    }

    @Test
    void adminAreaIsOpenToAdminsOnly() throws Exception {
        String url = "/api/v1/admin/users";

        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get(url).with(as("ADMIN"))).andExpect(status().isOk());
        mvc.perform(get(url).with(as("DEVELOPER"))).andExpect(status().isForbidden());
        mvc.perform(get(url).with(as("MANAGER"))).andExpect(status().isForbidden());
        mvc.perform(post(url).with(as("DEVELOPER", "MANAGER"))).andExpect(status().isForbidden());
    }

    @Test
    void delegationRevocationRouteRequiresAStaffToken() throws Exception {
        String url = "/api/v1/handover/delegations/1/revoke";

        mvc.perform(post(url)).andExpect(status().isUnauthorized());
        mvc.perform(post(url).with(as("DEVELOPER"))).andExpect(status().isOk());
        mvc.perform(post(url).with(as("MANAGER"))).andExpect(status().isOk());
        mvc.perform(post(url).with(as("ADMIN"))).andExpect(status().isForbidden());
    }

    @Test
    void anyOtherApiPathIsDeniedByDefault() throws Exception {
        mvc.perform(get("/api/v1/unknown")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/unknown").with(as("DEVELOPER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/unknown").with(as())).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/unknown").with(as("AUDITOR"))).andExpect(status().isForbidden());
    }

    @Test
    void firebaseManagerRoleClaimMapsToManagerAndIgnoresOtherRoleClaims() {
        AbstractAuthenticationToken token = converter.convert(jwtWith(
                "roles", List.of("MANAGER"), "scope", "ROLE_ADMIN", "role", "ADMIN"));

        assertThat(roleAuthorities(token)).containsExactly("ROLE_MANAGER");
    }

    @Test
    void aTokenWithoutARolesClaimGetsNoRoleAuthority() {
        AbstractAuthenticationToken token = converter.convert(jwtWith("scope", "admin"));

        assertThat(roleAuthorities(token)).isEmpty();
        assertThatThrownBy(() -> CurrentUserIdentity.from(token))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void anEmptyRolesClaimGetsNoRoleAuthority() {
        AbstractAuthenticationToken token = converter.convert(jwtWith("roles", List.of()));

        assertThat(roleAuthorities(token)).isEmpty();
        assertThatThrownBy(() -> CurrentUserIdentity.from(token))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aBlankRolesClaimGetsNoRoleAuthority() {
        AbstractAuthenticationToken token = converter.convert(jwtWith("roles", " "));

        assertThat(roleAuthorities(token)).isEmpty();
        assertThatThrownBy(() -> CurrentUserIdentity.from(token))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void unknownRolesNeverDefaultToManager() {
        AbstractAuthenticationToken token = converter.convert(jwtWith("roles", List.of("AUDITOR")));

        assertThat(roleAuthorities(token)).containsExactly("ROLE_AUDITOR");
    }

    /** Spring Security 7 會替 Bearer 登入額外加上 FACTOR_BEARER，這裡只看角色。 */
    private static List<String> roleAuthorities(AbstractAuthenticationToken token) {
        return token.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith("ROLE_")).toList();
    }

    private static Jwt jwtWith(Object... claims) {
        Jwt.Builder builder = Jwt.withTokenValue("t").header("alg", "RS256").subject("uid")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300));
        for (int i = 0; i < claims.length; i += 2) {
            builder.claim((String) claims[i], claims[i + 1]);
        }
        return builder.build();
    }
}
