package com.yudong.aistudy.controller;

import com.yudong.aistudy.common.result.Result;
import com.yudong.aistudy.model.dto.auth.RegisterDTO;
import com.yudong.aistudy.model.dto.auth.LoginDTO;
import com.yudong.aistudy.model.vo.auth.LoginVO;
import com.yudong.aistudy.model.vo.auth.UserVO;
import com.yudong.aistudy.service.AuthService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    public Result<UserVO> register(@RequestBody RegisterDTO dto) {
        return Result.ok(authService.register(dto));
    }

    @PostMapping("/login")
    public ResponseEntity<Result<LoginVO>> login(@RequestBody LoginDTO dto) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(Result.ok(authService.login(dto)));
    }
}
