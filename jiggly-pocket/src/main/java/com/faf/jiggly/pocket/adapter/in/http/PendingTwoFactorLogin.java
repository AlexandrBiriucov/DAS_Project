package com.faf.jiggly.pocket.adapter.in.http;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * Stored in the HTTP session between the password step and the code step of a 2FA login.
 * It is NOT a login: the security context stays empty, so every protected endpoint still answers 401.
 * It only says "this session passed the password check for this user and may now send a code".
 *
 * @param userId         the user who passed the password check
 * @param failedAttempts wrong codes so far; at {@link #MAX_FAILED_ATTEMPTS} the marker is removed
 * @param expiresAt      after this the marker is worthless (5 minutes after the password step)
 */
public record PendingTwoFactorLogin(String userId, int failedAttempts, Instant expiresAt) implements Serializable {

    /** Session attribute name. Only SessionLogin and TwoFactorController read or write it. */
    static final String SESSION_ATTRIBUTE = PendingTwoFactorLogin.class.getName();

    /** Brute force: 5 wrong codes per password step, then log in again. 5 guesses of 1,000,000 codes ≈ 0.0015 %. */
    static final int MAX_FAILED_ATTEMPTS = 5;

    public PendingTwoFactorLogin {
        Objects.requireNonNull(userId, "userId is null");
        Objects.requireNonNull(expiresAt, "expiresAt is null");
    }

    PendingTwoFactorLogin withFailedAttempt() {
        return new PendingTwoFactorLogin(userId, failedAttempts + 1, expiresAt);
    }

    boolean noAttemptsLeft() {
        return failedAttempts >= MAX_FAILED_ATTEMPTS;
    }
}
