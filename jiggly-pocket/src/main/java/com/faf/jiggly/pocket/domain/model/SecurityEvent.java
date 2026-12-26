package com.faf.jiggly.pocket.domain.model;

import java.time.Instant;
import java.util.UUID;

/**
 * One line of the admin's list of security events. {@code userId} and {@code email}: the account it is about, both null
 * for a failed login with an unknown email. {@code doneBy}: the admin's email, null if no admin was involved.
 */
public record SecurityEvent(AuditEventType type, UUID userId, String email, String browser, String system, String doneBy,
                            Instant createdAt) {
}
