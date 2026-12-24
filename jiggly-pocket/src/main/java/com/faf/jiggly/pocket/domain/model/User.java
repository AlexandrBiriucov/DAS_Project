package com.faf.jiggly.pocket.domain.model;

import java.util.Objects;

/**
 * @param role   what the account is for
 * @param locked an admin locked the account
 */
public record User(UserId id, String email, String passwordHash, TwoFactor twoFactor, Role role, boolean locked) {

    public User {
        Objects.requireNonNull(id, "id is null");
        Objects.requireNonNull(email, "email is null");
        Objects.requireNonNull(passwordHash, "passwordHash is null");
        Objects.requireNonNull(twoFactor, "twoFactor is null");
        Objects.requireNonNull(role, "role is null");
    }

    /** A normal, unlocked user without 2FA (every new registration). */
    public User(UserId id, String email, String passwordHash) {
        this(id, email, passwordHash, TwoFactor.off(), Role.USER, false);
    }
}
