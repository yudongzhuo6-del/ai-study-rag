package com.yudong.aistudy.model.vo.auth;

import java.time.Instant;

public record LoginVO(String accessToken, String tokenType, long expiresIn,
                      Instant expiresAt, UserVO user) {
}
