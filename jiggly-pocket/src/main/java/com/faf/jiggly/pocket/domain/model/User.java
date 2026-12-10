package com.faf.jiggly.pocket.domain.model;

import java.util.Objects;

public record User(UserId id, String email, String passwordHash, TwoFactor twoFactor) {

    public User {
        Objects.requireNonNull(id, "id is null");
        Objects.requireNonNull(email, "email is null");
        Objects.requireNonNull(passwordHash, "passwordHash is null");
        Objects.requireNonNull(twoFactor, "twoFactor is null");
    }

    /** A user without 2FA (every new registration). */
    public User(UserId id, String email, String passwordHash) {
        this(id, email, passwordHash, TwoFactor.off());
    }
}
