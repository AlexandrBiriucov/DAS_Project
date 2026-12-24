package com.faf.jiggly.pocket.domain.port;

import com.faf.jiggly.pocket.domain.model.UserId;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Logins that passed the password check and still wait for the 2FA code. */
public interface PendingLoginRepository {

    void create(UUID id, UserId userId, Instant expiresAt);

    /** The user of this pending login, if it is not expired and has fewer than {@code maxAttempts} attempts. */
    Optional<UserId> findUsable(UUID id, int maxAttempts, Instant now);

    /**
     * Counts one attempt, if the login is still usable. Atomic: of many parallel calls, at most {@code maxAttempts}
     * ever return true.
     */
    boolean countAttempt(UUID id, int maxAttempts, Instant now);

    /** Atomic: of several parallel calls, only one returns true. */
    boolean delete(UUID id);

    void deleteExpired(Instant now);

    void deleteAllOf(UserId userId);
}
