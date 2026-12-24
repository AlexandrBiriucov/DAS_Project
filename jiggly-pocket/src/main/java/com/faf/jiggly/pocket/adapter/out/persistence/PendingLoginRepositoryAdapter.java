package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.PendingLoginRepository;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** The Postgres implementation of the domain port {@link PendingLoginRepository}. The only bean of that type. */
@Component
public class PendingLoginRepositoryAdapter implements PendingLoginRepository {

    private final SpringDataPendingLoginRepository jpa;

    public PendingLoginRepositoryAdapter(SpringDataPendingLoginRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    public void create(UUID id, UserId userId, Instant expiresAt) {
        jpa.saveAndFlush(PendingLoginJpaEntity.newPendingLogin(id, userId.id(), expiresAt));
    }

    @Override
    public Optional<UserId> findUsable(UUID id, int maxAttempts, Instant now) {
        return jpa.findUsableUserId(id, maxAttempts, now).map(UserId::of);
    }

    @Override
    public boolean countAttempt(UUID id, int maxAttempts, Instant now) {
        return jpa.countAttempt(id, maxAttempts, now) == 1;
    }

    @Override
    public boolean delete(UUID id) {
        return jpa.deleteRow(id) == 1;
    }

    @Override
    public void deleteExpired(Instant now) {
        jpa.deleteExpired(now);
    }

    @Override
    public void deleteAllOf(UserId userId) {
        jpa.deleteAllOf(userId.id());
    }
}
