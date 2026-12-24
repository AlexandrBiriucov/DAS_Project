package com.faf.jiggly.pocket.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.session.web.http.CookieSerializer;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * The session cookie is "id.signature". The database holds only the id, so somebody who can read the table (a backup,
 * a leak) can't build a valid cookie: the signature (HMAC-SHA256) needs a key that is not in the database.
 */
class SignedSessionCookie implements CookieSerializer {

    private static final String ALGORITHM = "HmacSHA256";

    private final CookieSerializer cookie;
    private final byte[] key;

    /** @param masterKey the app's key; a separate key is derived from it, so files and cookies never share one */
    SignedSessionCookie(CookieSerializer cookie, byte[] masterKey) {
        this.cookie = cookie;
        this.key = hmac(masterKey, "jiggly session cookie v1");
    }

    @Override
    public void writeCookieValue(CookieValue value) {
        var id = value.getCookieValue();
        if (id == null || id.isEmpty()) {   // the session ended: the cookie is deleted
            cookie.writeCookieValue(value);
            return;
        }
        cookie.writeCookieValue(new CookieValue(value.getRequest(), value.getResponse(), id + "." + signature(id)));
    }

    /** Only ids with the right signature; everything else is treated as no cookie at all. */
    @Override
    public List<String> readCookieValues(HttpServletRequest request) {
        return cookie.readCookieValues(request).stream().map(this::verifiedId).flatMap(Optional::stream).toList();
    }

    private Optional<String> verifiedId(String value) {
        int dot = value.lastIndexOf('.');
        if (dot < 0) {
            return Optional.empty();
        }
        var id = value.substring(0, dot);
        var valid = MessageDigest.isEqual(signature(id).getBytes(StandardCharsets.UTF_8),   // constant time
                value.substring(dot + 1).getBytes(StandardCharsets.UTF_8));
        return valid ? Optional.of(id) : Optional.empty();
    }

    private String signature(String id) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(key, id));
    }

    private static byte[] hmac(byte[] key, String text) {
        try {
            var mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Signing the session cookie failed", e);
        }
    }
}
