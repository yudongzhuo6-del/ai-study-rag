package com.yudong.aistudy.security;

import com.yudong.aistudy.config.properties.JwtProperties;
import com.yudong.aistudy.model.vo.auth.LoginVO;
import com.yudong.aistudy.model.vo.auth.UserVO;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@Service
public class JwtTokenService {

    private final JwtEncoder encoder;
    private final JwtProperties properties;
    private final Clock clock;

    public JwtTokenService(JwtEncoder encoder, JwtProperties properties, Clock jwtClock) {
        this.encoder = encoder;
        this.properties = properties;
        this.clock = jwtClock;
    }

    public LoginVO issue(AppUserPrincipal principal) {
        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plusSeconds(properties.getTtlSeconds());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(principal.getUserId().toString())
                .issuer(properties.getIssuer()).audience(List.of(properties.getAudience()))
                .issuedAt(issuedAt).expiresAt(expiresAt).id(UUID.randomUUID().toString()).build();
        String token = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).build(), claims)).getTokenValue();
        return new LoginVO(token, "Bearer", properties.getTtlSeconds(), expiresAt,
                new UserVO(principal.getUserId(), principal.getUsername()));
    }
}
