package com.faf.jiggly.pocket.domain.model;


import java.time.Instant;
import java.util.UUID;

/**
 * What an admin may see about an account. Deliberately has no password hash, no 2FA secret and nothing about
 * the user's files, so the user list can never leak them.
 */
public record UserSummary(UUID id, String email, Role role, boolean locked, boolean twoFactorEnabled, Instant createdAt) {
}
