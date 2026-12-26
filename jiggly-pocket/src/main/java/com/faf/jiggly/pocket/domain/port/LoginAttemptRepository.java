package com.faf.jiggly.pocket.domain.port;

import java.time.Instant;
import java.util.Optional;

/** Counts login attempts per key. The keys are hashes, never an email or an IP address. */
public interface LoginAttemptRepository {

    /**
     * Counts one attempt, if the key is not blocked right now. From attempt number {@code free} on, the key is then
     * blocked: for 1 minute, and twice as long after each further attempt, up to {@code maxBlockMinutes}.
     * Atomic: of many parallel calls, at most {@code free} return true before the block.
     */
    boolean count(String key, int free, int maxBlockMinutes, Instant now);

    Optional<Instant> blockedUntil(String key);

    void reset(String key);

    /** Takes back the attempt just counted. */
    void uncount(String key);

    void deleteOlderThan(Instant moment);
}
