package com.faf.jiggly.pocket.domain.usecase;

import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.OptionalLong;
import java.util.regex.Pattern;

/**
 * TOTP (RFC 6238), the codes authenticator apps (Google/Microsoft Authenticator, Aegis) show:
 * HMAC-SHA1, 6 digits, 30-second time steps.
 *
 * <p>How a code is made: time step = seconds since 1970 / 30; HMAC-SHA1(secret, time step);
 * take 4 bytes of the result at an offset chosen by its last byte ("dynamic truncation", RFC 4226);
 * that number mod 1,000,000 is the 6-digit code. App and server share only the secret and the clock.
 *
 * <p>This class only works with the Base32 secret in memory. Storing it (encrypted), replay protection and
 * attempt limits are done by its callers (later 2FA steps). It never logs secrets or codes.
 */
@Service
public class TotpService {

    public static final int SECRET_BYTES = 20;          // 160 bits, as RFC 4226 recommends
    static final int DIGITS = 6;
    static final long STEP_SECONDS = 30;
    static final int ALLOWED_DRIFT_STEPS = 1;           // accept the previous and the next code too (clock drift)
    private static final String ISSUER = "Jiggly";
    private static final Pattern SIX_DIGITS = Pattern.compile("[0-9]{6}");   // ASCII digits only

    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public TotpService(Clock clock) {
        this.clock = clock;
    }

    /** A new random secret (160 bits from SecureRandom), Base32: what the user types or scans into the app. */
    public String generateSecret() {
        var bytes = new byte[SECRET_BYTES];
        random.nextBytes(bytes);
        return Base32.encode(bytes);
    }

    /**
     * The "otpauth://" link a QR code contains (Google Authenticator key URI format). The email is URL-encoded,
     * so characters like '@', '&' or '?' can't break the link.
     */
    public String otpauthUrl(String email, String base32Secret) {
        var label = ISSUER + ":" + urlEncode(email);
        return "otpauth://totp/" + label
                + "?secret=" + base32Secret
                + "&issuer=" + ISSUER
                + "&algorithm=SHA1&digits=" + DIGITS + "&period=" + STEP_SECONDS;
    }

    /**
     * Checks a code against the current time step and one step before and after.
     * Returns the time step the code matched (callers store it to stop the same code being used twice),
     * or empty if the code is wrong, expired or not exactly 6 ASCII digits.
     * All three steps are always compared, in constant time, so the response time doesn't leak
     * how close a guess was.
     */
    public OptionalLong verify(String base32Secret, String code) {
        if (code == null || !SIX_DIGITS.matcher(code).matches()) {
            return OptionalLong.empty();
        }
        var key = Base32.decode(base32Secret);
        var given = code.getBytes(StandardCharsets.US_ASCII);
        var current = currentStep();
        long matched = -1;
        for (long step = current - ALLOWED_DRIFT_STEPS; step <= current + ALLOWED_DRIFT_STEPS; step++) {
            var expected = codeAt(key, step).getBytes(StandardCharsets.US_ASCII);
            if (MessageDigest.isEqual(expected, given)) {   // constant-time comparison
                matched = step;
            }
        }
        return matched >= 0 ? OptionalLong.of(matched) : OptionalLong.empty();
    }

    /** The 30-second time step "now", from the injected Clock (fixed in tests). */
    public long currentStep() {
        return Math.floorDiv(clock.instant().getEpochSecond(), STEP_SECONDS);
    }

    /** The 6-digit code for one time step (RFC 4226 HOTP with the time step as counter). */
    static String codeAt(byte[] key, long step) {
        try {
            var mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            var hash = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(step).array());
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);
            return String.format("%06d", binary % 1_000_000);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA1 not available", e);
        }
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
