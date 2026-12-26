package com.faf.jiggly.pocket.domain.usecase;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;

/**
 * HMAC-SHA256 for values that must be recognized again but not stored readable, like IP addresses. A normal hash would not do
 */
@Component
class KeyedHash {

    private static final String ALGORITHM = "HmacSHA256";

    private final byte[] key;

    /** A separate key is derived from the app's key, so it is never used for two things. */
    KeyedHash(@Value("${jiggly.encryption-key}") String base64Key) {
        this.key = hmac(Base64.getDecoder().decode(base64Key), "jiggly login attempts v1");
    }

    String of(String text) {
        return HexFormat.of().formatHex(hmac(key, text));
    }

    private static byte[] hmac(byte[] key, String text) {
        try {
            var mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Hashing failed", e);
        }
    }
}
