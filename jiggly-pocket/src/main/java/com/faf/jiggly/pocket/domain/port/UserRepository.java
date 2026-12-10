package com.faf.jiggly.pocket.domain.port;

import com.faf.jiggly.pocket.domain.model.TwoFactor;
import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.model.UserId;

import java.util.Optional;

public interface UserRepository {

    /** Inserts a new user; never overwrites an existing one. */
    User save(User user);

    Optional<User> findByEmail(String email);

    Optional<User> findById(UserId id);

    /** Replaces the user's 2FA state (secrets already encrypted). Only these columns change. */
    void updateTwoFactor(UserId id, TwoFactor twoFactor);
}
