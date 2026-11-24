package com.yudong.aistudy.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yudong.aistudy.common.exception.BusinessException;
import com.yudong.aistudy.mapper.AppUserMapper;
import com.yudong.aistudy.model.dto.auth.RegisterDTO;
import com.yudong.aistudy.model.dto.auth.LoginDTO;
import com.yudong.aistudy.model.vo.auth.LoginVO;
import com.yudong.aistudy.security.AppUserPrincipal;
import com.yudong.aistudy.security.JwtTokenService;
import com.yudong.aistudy.model.entity.AppUser;
import com.yudong.aistudy.model.vo.auth.UserVO;
import com.yudong.aistudy.service.AuthService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Locale;

@Service
public class AuthServiceImpl implements AuthService {

    private final AppUserMapper appUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtTokenService jwtTokenService;

    public AuthServiceImpl(AppUserMapper appUserMapper, PasswordEncoder passwordEncoder,
                           AuthenticationManager authenticationManager, JwtTokenService jwtTokenService) {
        this.appUserMapper = appUserMapper;
        this.passwordEncoder = passwordEncoder;
        this.authenticationManager = authenticationManager;
        this.jwtTokenService = jwtTokenService;
    }

    @Override
    public LoginVO login(LoginDTO dto) {
        if (dto == null || dto.getUsername() == null || dto.getPassword() == null
                || !dto.getUsername().trim().toLowerCase(Locale.ROOT).matches("[a-z0-9_]{3,64}")
                || dto.getPassword().isBlank()
                || dto.getPassword().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BadCredentialsException("Invalid username or password");
        }
        Authentication authenticated = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(dto.getUsername(), dto.getPassword()));
        return jwtTokenService.issue((AppUserPrincipal) authenticated.getPrincipal());
    }

    @Override
    public UserVO register(RegisterDTO dto) {
        if (dto == null || dto.getUsername() == null) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "Username is required");
        }
        String username = dto.getUsername().trim().toLowerCase(Locale.ROOT);
        if (!username.matches("[a-z0-9_]{3,64}")) {
            throw new BusinessException(HttpStatus.BAD_REQUEST,
                    "Username must contain 3 to 64 letters, digits or underscores");
        }
        String password = dto.getPassword();
        if (password == null || password.codePointCount(0, password.length()) < 12
                || password.getBytes(StandardCharsets.UTF_8).length > 72 || password.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST,
                    "Password must contain at least 12 characters and at most 72 UTF-8 bytes");
        }

        if (appUserMapper.selectCount(new LambdaQueryWrapper<AppUser>()
                .eq(AppUser::getUsername, username)) > 0) {
            throw duplicateUsername();
        }

        AppUser user = new AppUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setEnabled(true);
        LocalDateTime now = LocalDateTime.now();
        user.setCreateTime(now);
        user.setUpdateTime(now);
        try {
            appUserMapper.insert(user);
        } catch (DuplicateKeyException e) {
            // The unique index also protects concurrent registrations of the same name.
            throw duplicateUsername();
        }
        return new UserVO(user.getId(), user.getUsername());
    }

    private BusinessException duplicateUsername() {
        return new BusinessException(HttpStatus.CONFLICT, "Username already exists");
    }
}
