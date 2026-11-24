package com.yudong.aistudy.security;

import com.yudong.aistudy.common.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CurrentUserTest {

    private final CurrentUser currentUser = new CurrentUser();

    @BeforeEach
    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "42", "9223372036854775807"})
    void returnsPositiveLongFromAuthenticatedJwt(String subject) {
        authenticate(subject);
        assertThat(currentUser.requireUserId()).isEqualTo(Long.valueOf(subject));
    }

    @Test
    void readsSubjectRatherThanAuthenticationName() {
        setAuthentication(new JwtAuthenticationToken(jwt("42"), List.of(), "another-name"));
        assertThat(currentUser.requireUserId()).isEqualTo(42L);
    }

    @Test
    void rejectsMissingAuthentication() {
        assertUnauthorized();
    }

    @Test
    void rejectsUnauthenticatedJwt() {
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(jwt("42"), List.of());
        authentication.setAuthenticated(false);
        setAuthentication(authentication);
        assertUnauthorized();
    }

    @Test
    void rejectsAnonymousUserEvenWhenMarkedAuthenticated() {
        AnonymousAuthenticationToken anonymous = new AnonymousAuthenticationToken("test-key", "anonymousUser",
                List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));
        assertThat(anonymous.isAuthenticated()).isTrue();
        setAuthentication(anonymous);
        assertUnauthorized();
    }

    @Test
    void rejectsOtherAuthenticationTypesEvenWithJwtPrincipal() {
        setAuthentication(UsernamePasswordAuthenticationToken.authenticated(jwt("42"), null, List.of()));
        assertUnauthorized();
    }

    @Test
    void rejectsUnexpectedPrincipalType() {
        setAuthentication(new JwtAuthenticationToken(jwt("42"), List.of()) {
            @Override
            public Object getPrincipal() {
                return "42";
            }
        });
        assertUnauthorized();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "alice", "1.5", "0", "-1", "9223372036854775808", " 42 "})
    void rejectsMissingMalformedNonPositiveOrOverflowingSubject(String subject) {
        authenticate(subject);
        assertUnauthorized();
    }

    @Test
    void rejectsNonStringSubject() {
        authenticate(42L);
        assertUnauthorized();
    }

    @Test
    void readsContextOnEveryCallWithoutCachingPreviousUser() {
        authenticate("42");
        assertThat(currentUser.requireUserId()).isEqualTo(42L);
        authenticate("84");
        assertThat(currentUser.requireUserId()).isEqualTo(84L);
        SecurityContextHolder.clearContext();
        assertUnauthorized();
    }

    private void assertUnauthorized() {
        BusinessException exception = assertThrows(BusinessException.class, currentUser::requireUserId);
        assertThat(exception.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private void authenticate(Object subject) {
        setAuthentication(new JwtAuthenticationToken(jwt(subject), List.of()));
    }

    private void setAuthentication(Authentication authentication) {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
    }

    private Jwt jwt(Object subject) {
        Jwt.Builder builder = Jwt.withTokenValue("test-only-token").header("alg", "RS256")
                .claim("test", true);
        if (subject != null) {
            builder.claim("sub", subject);
        }
        return builder.build();
    }
}
