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
 * @param failedAttempts wrong codes so far (the 5-attempt limit is enforced in 2FA.4)
 * @param expiresAt      after this the marker is worthless (the 5-minute expiry is enforced in 2FA.4)
 */
public record PendingTwoFactorLogin(String userId, int failedAttempts, Instant expiresAt) implements Serializable {

    /** Session attribute name. Only SessionLogin and TwoFactorController read or write it. */
    static final String SESSION_ATTRIBUTE = PendingTwoFactorLogin.class.getName();

    public PendingTwoFactorLogin {
        Objects.requireNonNull(userId, "userId is null");
        Objects.requireNonNull(expiresAt, "expiresAt is null");
    }
}
