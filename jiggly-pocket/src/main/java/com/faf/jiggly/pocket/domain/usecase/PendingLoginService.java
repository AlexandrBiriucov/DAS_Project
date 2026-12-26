package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.PendingLoginRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * The time between the password step and the code step of a 2FA login. A pending login is NOT a login: it only says
 * "somebody passed the password check for this user and may now try a code", for 5 minutes and 5 attempts.
 */
@Service
public class PendingLoginService {

    /** Brute force: 5 codes per password step, then the password again. */
    static final int MAX_ATTEMPTS = 5;
    static final Duration LIFETIME = Duration.ofMinutes(5);

    private final PendingLoginRepository repository;
    private final Clock clock;

    public PendingLoginService(PendingLoginRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** After a correct password. Returns the random id of the pending login. */
    public UUID start(UserId userId) {
        var now = clock.instant();
        repository.deleteExpired(now);
        var id = UUID.randomUUID();
        repository.create(id, userId, now.plus(LIFETIME));
        return id;
    }

    /** Empty if unknown, expired or used up. */
    public Optional<UserId> find(UUID id) {
        return repository.findUsable(id, MAX_ATTEMPTS, clock.instant());
    }

    /**
     * Must be called BEFORE a code is checked, and the code only checked if this returns true. The other way round
     * (check first, count afterwards), parallel requests would all be checked before the first one is counted.
     */
    public boolean useAttempt(UUID id) {
        return repository.countAttempt(id, MAX_ATTEMPTS, clock.instant());
    }

    /** Ends the pending login. True for exactly one caller, so it can become only one login. */
    public boolean finish(UUID id) {
        return repository.delete(id);
    }

    /** After a password change: whoever is at the code step got there with the old password. */
    public void cancelAll(UserId userId) {
        repository.deleteAllOf(userId);
    }
}
