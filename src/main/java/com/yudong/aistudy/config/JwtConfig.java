package com.yudong.aistudy.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.yudong.aistudy.config.properties.JwtProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

@Configuration
@EnableConfigurationProperties(JwtProperties.class)
public class JwtConfig {

    @Bean
    public Clock jwtClock() {
        return Clock.systemUTC();
    }

    @Bean
    public RSAKey jwtRsaKey(JwtProperties properties) {
        if (properties.getTtlSeconds() <= 0 || properties.getTtlSeconds() > 86400
                || properties.getIssuer() == null || properties.getIssuer().isBlank()
                || properties.getAudience() == null || properties.getAudience().isBlank()) {
            throw new IllegalStateException("JWT issuer/audience must be set and TTL must be 1 to 86400 seconds");
        }
        try {
            KeyFactory factory = KeyFactory.getInstance("RSA");
            RSAPrivateKey privateKey = (RSAPrivateKey) factory.generatePrivate(new PKCS8EncodedKeySpec(
                    Base64.getDecoder().decode(properties.getPrivateKeyBase64())));
            RSAPublicKey publicKey = (RSAPublicKey) factory.generatePublic(new X509EncodedKeySpec(
                    Base64.getDecoder().decode(properties.getPublicKeyBase64())));
            if (publicKey.getModulus().bitLength() < 2048
                    || !publicKey.getModulus().equals(privateKey.getModulus())) {
                throw new IllegalArgumentException("Invalid RSA key pair");
            }
            return new RSAKey.Builder(publicKey).privateKey(privateKey).build();
        } catch (Exception e) {
            // Do not include key values or their parsing errors in startup diagnostics.
            throw new IllegalStateException("Configure JWT_PRIVATE_KEY_BASE64 (PKCS#8) and "
                    + "JWT_PUBLIC_KEY_BASE64 (X.509) as a matching RSA key pair of at least 2048 bits");
        }
    }

    @Bean
    public JwtEncoder jwtEncoder(RSAKey jwtRsaKey) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwtRsaKey)));
    }

    @Bean
    public JwtDecoder jwtDecoder(RSAKey jwtRsaKey, JwtProperties properties, Clock jwtClock) throws Exception {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(jwtRsaKey.toRSAPublicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(jwtClock);
        OAuth2TokenValidator<Jwt> requiredClaims = jwt -> {
            try {
                Instant issuedAt = jwt.getIssuedAt();
                Instant expiresAt = jwt.getExpiresAt();
                if (Long.parseLong(jwt.getSubject()) > 0 && issuedAt != null && expiresAt != null
                        && !issuedAt.isAfter(jwtClock.instant()) && expiresAt.isAfter(issuedAt)
                        && jwt.getAudience().contains(properties.getAudience())
                        && expiresAt.isAfter(jwtClock.instant())) {
                    return OAuth2TokenValidatorResult.success();
                }
            } catch (RuntimeException ignored) {
                // Missing or malformed claims are authentication failures.
            }
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Invalid JWT claims", null));
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps,
                new JwtIssuerValidator(properties.getIssuer()), requiredClaims));
        return decoder;
    }
}
