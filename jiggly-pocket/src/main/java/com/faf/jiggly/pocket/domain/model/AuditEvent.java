package com.faf.jiggly.pocket.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * One line of the audit log.
 *
 * @param user  the account it is about; empty for a failed login with an unknown email
 * @param actor who did it, only if that was somebody else (an admin)
 */
public record AuditEvent(AuditEventType type, Optional<UserId> user, Optional<UserId> actor,
                         String browser, String system, Instant createdAt) {
    public AuditEvent {
        Objects.requireNonNull(type, "type is null");
        Objects.requireNonNull(user, "user is null");
        Objects.requireNonNull(actor, "actor is null");
        Objects.requireNonNull(browser, "browser is null");
        Objects.requireNonNull(system, "system is null");
        Objects.requireNonNull(createdAt, "createdAt is null");
    }
}
