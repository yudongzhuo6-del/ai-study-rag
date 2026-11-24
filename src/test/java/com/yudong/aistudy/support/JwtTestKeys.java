package com.yudong.aistudy.support;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

/** Ephemeral test-only keys; never used by application configuration. */
public final class JwtTestKeys {

    private static final KeyPair KEY_PAIR = generate();
    public static final String PRIVATE_KEY_BASE64 = Base64.getEncoder().encodeToString(KEY_PAIR.getPrivate().getEncoded());
    public static final String PUBLIC_KEY_BASE64 = Base64.getEncoder().encodeToString(KEY_PAIR.getPublic().getEncoded());

    private JwtTestKeys() {
    }

    public static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot generate test keys", e);
        }
    }
}
