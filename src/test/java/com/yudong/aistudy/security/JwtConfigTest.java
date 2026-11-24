package com.yudong.aistudy.security;

import com.yudong.aistudy.config.JwtConfig;
import com.yudong.aistudy.config.properties.JwtProperties;
import com.yudong.aistudy.support.JwtTestKeys;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtConfigTest {

    @Test
    void missingOrInvalidKeysFailStartupWithoutGeneratingFallbackKeys() {
        JwtConfig config = new JwtConfig();
        JwtProperties properties = new JwtProperties();
        assertThatThrownBy(() -> config.jwtRsaKey(properties)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_PRIVATE_KEY_BASE64");
        properties.setPrivateKeyBase64("not-base64");
        properties.setPublicKeyBase64(JwtTestKeys.PUBLIC_KEY_BASE64);
        assertThatThrownBy(() -> config.jwtRsaKey(properties)).isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("not-base64");
    }

    @Test
    void mismatchedKeysAndUnboundedTokenLifetimeAreRejected() {
        JwtConfig config = new JwtConfig();
        JwtProperties properties = new JwtProperties();
        properties.setPrivateKeyBase64(JwtTestKeys.PRIVATE_KEY_BASE64);
        properties.setPublicKeyBase64(Base64.getEncoder().encodeToString(JwtTestKeys.generate().getPublic().getEncoded()));
        assertThatThrownBy(() -> config.jwtRsaKey(properties)).isInstanceOf(IllegalStateException.class);
        properties.setPublicKeyBase64(JwtTestKeys.PUBLIC_KEY_BASE64);
        properties.setTtlSeconds(0);
        assertThatThrownBy(() -> config.jwtRsaKey(properties)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TTL");
    }
}
