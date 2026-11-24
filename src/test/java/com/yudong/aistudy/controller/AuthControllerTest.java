package com.yudong.aistudy.controller;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yudong.aistudy.common.exception.GlobalExceptionHandler;
import com.yudong.aistudy.config.PasswordConfig;
import com.yudong.aistudy.mapper.AppUserMapper;
import com.yudong.aistudy.model.entity.AppUser;
import com.yudong.aistudy.service.impl.AuthServiceImpl;
import com.yudong.aistudy.security.JwtTokenService;
import org.springframework.security.authentication.AuthenticationManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AuthControllerTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final PasswordEncoder encoder = new PasswordConfig().passwordEncoder();
    private AppUserMapper mapper;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mapper = mock(AppUserMapper.class);
        when(mapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(mapper.insert(any(AppUser.class))).thenAnswer(invocation -> {
            invocation.<AppUser>getArgument(0).setId(101L);
            return 1;
        });
        mvc = MockMvcBuilders.standaloneSetup(
                        new AuthController(new AuthServiceImpl(mapper, encoder,
                                mock(AuthenticationManager.class), mock(JwtTokenService.class))))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void registersNormalizedUserWithHashAndReturnsOnlyPublicFields() throws Exception {
        register("  Alice_01  ", "correct-horse-password")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(101))
                .andExpect(jsonPath("$.data.username").value("alice_01"))
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());

        ArgumentCaptor<AppUser> captor = ArgumentCaptor.forClass(AppUser.class);
        verify(mapper).insert(captor.capture());
        AppUser user = captor.getValue();
        assertThat(user.getPasswordHash()).startsWith("{bcrypt}")
                .doesNotContain("correct-horse-password");
        assertThat(encoder.matches("correct-horse-password", user.getPasswordHash())).isTrue();
        assertThat(encoder.matches("wrong-password", user.getPasswordHash())).isFalse();
        assertThat(user.getEnabled()).isTrue();
        assertThat(objectMapper.writeValueAsString(user)).doesNotContain("password");
    }

    @Test
    void returnsConflictForExistingUsername() throws Exception {
        when(mapper.selectCount(any(Wrapper.class))).thenReturn(1L);
        register("alice_01", "correct-horse-password").andExpect(status().isConflict());
        verify(mapper, never()).insert(any(AppUser.class));
    }

    @Test
    void returnsConflictWhenConcurrentInsertHitsUniqueIndex() throws Exception {
        when(mapper.insert(any(AppUser.class))).thenThrow(new DuplicateKeyException("duplicate"));
        register("alice_01", "correct-horse-password")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Username already exists"));
    }

    @Test
    void rejectsInvalidUsernameAndShortOrOverlongPasswordsBeforeDatabaseAccess() throws Exception {
        register("ab", "correct-horse-password").andExpect(status().isBadRequest());
        register("alice@example", "correct-horse-password").andExpect(status().isBadRequest());
        register("alice", "short").andExpect(status().isBadRequest());
        register("alice", "a".repeat(73)).andExpect(status().isBadRequest());
        register("alice", "密".repeat(25)).andExpect(status().isBadRequest());
        verifyNoInteractions(mapper);
    }

    @Test
    void acceptsExactBcryptByteLimitAndDoesNotTrimPassword() throws Exception {
        String password = " " + "a".repeat(70) + " ";
        register("alice", password).andExpect(status().isOk());
        ArgumentCaptor<AppUser> captor = ArgumentCaptor.forClass(AppUser.class);
        verify(mapper).insert(captor.capture());
        assertThat(encoder.matches(password, captor.getValue().getPasswordHash())).isTrue();
        assertThat(encoder.matches(password.trim(), captor.getValue().getPasswordHash())).isFalse();
    }

    @Test
    void rejectsMissingCredentials() throws Exception {
        mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"alice\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(mapper);
    }

    @Test
    void samePasswordUsesDifferentSaltForEachAccount() throws Exception {
        register("alice", "correct-horse-password").andExpect(status().isOk());
        register("bobby", "correct-horse-password").andExpect(status().isOk());
        ArgumentCaptor<AppUser> captor = ArgumentCaptor.forClass(AppUser.class);
        verify(mapper, times(2)).insert(captor.capture());
        assertThat(captor.getAllValues().get(0).getPasswordHash())
                .isNotEqualTo(captor.getAllValues().get(1).getPasswordHash());
    }

    @Test
    void rejectsMissingOrMalformedJsonBody() throws Exception {
        mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(mapper);
    }

    private org.springframework.test.web.servlet.ResultActions register(String username, String password)
            throws Exception {
        return mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("username", username, "password", password))));
    }
}
