package com.faf.jiggly.pocket.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.UUID;

/** One row of {@code pending_logins} (V4__add_pending_logins.sql). Changed only by the queries in the repository. */
@Entity
@Table(name = "pending_logins")
public class PendingLoginJpaEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "attempts", nullable = false, updatable = false)
    private int attempts;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    /** See UserJpaEntity: a new row is always a plain INSERT. */
    @Transient
    private boolean newEntity;

    /** For JPA only. */
    protected PendingLoginJpaEntity() {
    }

    static PendingLoginJpaEntity newPendingLogin(UUID id, UUID userId, Instant expiresAt) {
        var entity = new PendingLoginJpaEntity();
        entity.id = id;
        entity.userId = userId;
        entity.expiresAt = expiresAt;
        entity.newEntity = true;
        return entity;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        newEntity = false;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }
}
