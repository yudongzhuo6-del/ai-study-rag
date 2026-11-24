package com.yudong.aistudy.config.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "security.jwt")
public class JwtProperties {

    private String privateKeyBase64;
    private String publicKeyBase64;
    private String issuer = "ai-study-rag";
    private String audience = "ai-study-rag-api";
    private long ttlSeconds = 1800;
}
