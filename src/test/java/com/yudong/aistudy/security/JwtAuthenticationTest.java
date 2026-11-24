package com.yudong.aistudy.security;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yudong.aistudy.config.JwtConfig;
import com.yudong.aistudy.config.PasswordConfig;
import com.yudong.aistudy.config.SecurityConfig;
import com.yudong.aistudy.controller.AuthController;
import com.yudong.aistudy.controller.TestController;
import com.yudong.aistudy.mapper.AppUserMapper;
import com.yudong.aistudy.model.entity.AppUser;
import com.yudong.aistudy.service.impl.AuthServiceImpl;
import com.yudong.aistudy.support.JwtTestKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {AuthController.class, TestController.class}, properties = {
        "spring.config.import=", "security.cors.allowed-origins=http://localhost:5173"
})
@Import({SecurityConfig.class, JwtConfig.class, PasswordConfig.class, AuthServiceImpl.class,
        DatabaseUserDetailsService.class, DatabaseJwtAuthenticationConverter.class,
        JwtTokenService.class, RestSecurityHandler.class, JwtAuthenticationTest.ProbeController.class})
class JwtAuthenticationTest {

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        registry.add("security.jwt.private-key-base64", () -> JwtTestKeys.PRIVATE_KEY_BASE64);
        registry.add("security.jwt.public-key-base64", () -> JwtTestKeys.PUBLIC_KEY_BASE64);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired JwtDecoder decoder;
    @Autowired JwtEncoder encoder;
    @MockBean AppUserMapper mapper;
    private AppUser user;

    @BeforeEach
    void setUp() {
        user = new AppUser();
        user.setId(42L);
        user.setUsername("alice");
        user.setPasswordHash(passwordEncoder.encode("correct-horse-password"));
        user.setEnabled(true);
        when(mapper.selectOne(any(Wrapper.class))).thenReturn(user);
        when(mapper.selectById(42L)).thenReturn(user);
    }

    @Test
    void logsInWithAuthenticationManagerAndUsesRealSignedTokenInSecurityContext() throws Exception {
        MvcResult login = login("  ALICE  ", "correct-horse-password")
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.data.expiresIn").value(1800))
                .andExpect(jsonPath("$.data.user.id").value(42))
                .andExpect(jsonPath("$.data.user.passwordHash").doesNotExist()).andReturn();
        String token = objectMapper.readTree(login.getResponse().getContentAsString()).at("/data/accessToken").asText();
        Jwt jwt = decoder.decode(token);
        assertThat(jwt.getSubject()).isEqualTo("42");
        assertThat(jwt.getHeaders().get("alg")).isEqualTo("RS256");
        assertThat(jwt.getIssuedAt()).isNotNull();
        assertThat(jwt.getExpiresAt()).isEqualTo(jwt.getIssuedAt().plusSeconds(1800));
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("ai-study-rag");
        assertThat(jwt.getAudience()).containsExactly("ai-study-rag-api");

        mvc.perform(get("/security-test/principal").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("id").value("42"))
                .andExpect(jsonPath("authenticated").value(true));
        verify(mapper).selectOne(any(Wrapper.class));
        verify(mapper).selectById(42L);
    }

    @Test
    void wrongPasswordReturnsJson401AndNoToken() throws Exception {
        login("alice", "wrong-password")
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("Invalid username or password"))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void unknownUserAndDisabledUserReturnSameLoginFailure() throws Exception {
        when(mapper.selectOne(any(Wrapper.class))).thenReturn(null);
        login("missing", "correct-horse-password").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid username or password"));
        user.setEnabled(false);
        when(mapper.selectOne(any(Wrapper.class))).thenReturn(user);
        login("alice", "correct-horse-password").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid username or password"));
    }

    @Test
    void emptyOrOversizedCredentialsNeverReachAuthenticationProvider() throws Exception {
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        login("alice", "a".repeat(73)).andExpect(status().isUnauthorized());
        login("alice", " ").andExpect(status().isUnauthorized());
        verify(mapper, never()).selectOne(any(Wrapper.class));
    }

    @Test
    void registerRemainsAnonymousAndNeedsNoCsrfToken() throws Exception {
        when(mapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(mapper.insert(any(AppUser.class))).thenAnswer(invocation -> {
            invocation.<AppUser>getArgument(0).setId(43L);
            return 1;
        });
        mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"bobby\",\"password\":\"correct-horse-password\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(43));
    }

    @Test
    void allBusinessPathsRequireBearerAuthentication() throws Exception {
        for (String path : List.of("/test", "/document/list", "/file/1/download-url", "/eval/datasets")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                    .andExpect(jsonPath("$.code").value(401));
        }
        mvc.perform(post("/chat/ask").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/auth/login")).andExpect(status().isUnauthorized());
    }

    @Test
    void malformedAndTamperedTokensReturnJson401() throws Exception {
        assertRejected("not-a-jwt");
        String[] parts = validToken().split("\\.");
        parts[2] = (parts[2].startsWith("A") ? "B" : "A") + parts[2].substring(1);
        assertRejected(String.join(".", parts));
    }

    @Test
    void expiredTokenIsRejectedBeforeLoadingAccount() throws Exception {
        Instant now = Instant.now();
        assertRejected(sign(claims().issuedAt(now.minusSeconds(120)).expiresAt(now.minusSeconds(30))));
        verify(mapper, never()).selectById(any());
    }

    @Test
    void wrongIssuerAudienceAndMissingOrInvalidClaimsAreRejected() throws Exception {
        assertRejected(sign(claims().issuer("another-app")));
        assertRejected(sign(claims().audience(List.of("another-api"))));
        assertRejected(sign(claims().subject("not-a-user-id")));
        assertRejected(sign(claims().subject("0")));
        assertRejected(sign(claims().claims(values -> values.remove("exp"))));
        assertRejected(sign(claims().claims(values -> values.remove("iat"))));
        assertRejected(sign(claims().issuedAt(Instant.now().plusSeconds(120))));
    }

    @Test
    void deletedOrDisabledAccountCannotUsePreviouslyIssuedToken() throws Exception {
        String token = validToken();
        user.setEnabled(false);
        assertRejected(token);
        when(mapper.selectById(42L)).thenReturn(null);
        assertRejected(token);
    }

    @Test
    void authenticatedRequestWithInsufficientAuthorityReturnsJson403() throws Exception {
        mvc.perform(get("/security-test/admin").header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("Access denied"));
    }

    @Test
    void statelessRequestsDoNotCreateSessionOrReusePreviousAuthentication() throws Exception {
        MvcResult login = login("alice", "correct-horse-password").andExpect(status().isOk()).andReturn();
        assertThat(login.getRequest().getSession(false)).isNull();
        String token = objectMapper.readTree(login.getResponse().getContentAsString()).at("/data/accessToken").asText();
        MvcResult authenticated = mvc.perform(get("/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE)).andReturn();
        assertThat(authenticated.getRequest().getSession(false)).isNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        mvc.perform(get("/test")).andExpect(status().isUnauthorized());
    }

    @Test
    void queryParametersAndBasicAuthenticationCannotReplaceBearerHeader() throws Exception {
        mvc.perform(get("/test").param("access_token", validToken())).andExpect(status().isUnauthorized());
        mvc.perform(get("/test").header(HttpHeaders.AUTHORIZATION, "Basic YWxpY2U6cGFzc3dvcmQ="))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/login")).andExpect(status().isUnauthorized());
    }

    @Test
    void allowedCorsPreflightIsAnonymousAndDisallowedOriginReturnsJson403() throws Exception {
        mvc.perform(options("/test").header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
        mvc.perform(options("/test").header(HttpHeaders.ORIGIN, "https://untrusted.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/test").header(HttpHeaders.ORIGIN, "http://localhost:5173"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"));
    }

    private org.springframework.test.web.servlet.ResultActions login(String username, String password) throws Exception {
        return mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("username", username, "password", password))));
    }

    private JwtClaimsSet.Builder claims() {
        Instant now = Instant.now();
        return JwtClaimsSet.builder().subject("42").issuer("ai-study-rag")
                .audience(List.of("ai-study-rag-api")).issuedAt(now.minusSeconds(1)).expiresAt(now.plusSeconds(1800));
    }

    private String validToken() {
        return sign(claims());
    }

    private String sign(JwtClaimsSet.Builder claims) {
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(),
                claims.build())).getTokenValue();
    }

    private void assertRejected(String token) throws Exception {
        mvc.perform(get("/test").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @RestController
    static class ProbeController {
        @GetMapping("/security-test/principal")
        Map<String, Object> principal(Authentication authentication) {
            return Map.of("id", authentication.getName(), "authenticated", authentication.isAuthenticated());
        }

        @GetMapping("/security-test/admin")
        @PreAuthorize("hasRole('ADMIN')")
        String admin() {
            return "admin only";
        }
    }
}
