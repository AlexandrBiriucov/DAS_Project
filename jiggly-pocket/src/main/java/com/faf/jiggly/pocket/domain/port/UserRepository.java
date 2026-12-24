package com.faf.jiggly.pocket.domain.port;

import com.faf.jiggly.pocket.domain.model.Role;
import com.faf.jiggly.pocket.domain.model.TwoFactor;
import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.model.UserPage;

import java.util.Optional;

public interface UserRepository {

    /** Inserts a new user; never overwrites an existing one. */
    User save(User user);

    Optional<User> findByEmail(String email);

    Optional<User> findById(UserId id);

    boolean existsByRole(Role role);

    /** Replaces the user's 2FA state (secrets already encrypted). Only these columns change. */
    void updateTwoFactor(UserId id, TwoFactor twoFactor);

    /**
     * Replay protection: records {@code step} as the last accepted TOTP time step, but only if it is newer than
     * the stored one. Atomic: of two concurrent calls with the same step, only one returns true.
     */
    boolean acceptTimeStepIfNewer(UserId id, long step);


    //calculate all users
    long countUsers();



    //calculate users that have 2fa on
    long countTwoFactor();



    //calculate locked users
    long countLocked();

    /**
     * One page of the accounts whose email contains {@code search} (lower case; empty: all accounts), sorted by email;
     * {@code page} counts from 0. The file counts are not filled in (0).
     */
    UserPage findPage(String search, int page, int size);

    /**
     * Locks or unlocks a normal user (role USER). Changes nothing else and never touches an admin account.
     * Returns false if there is no such normal user.
     */
    boolean setLocked(UserId id, boolean locked);

    /** Atomic: changes the hash only if it is still {@code oldHash}. Changes nothing else. */
    boolean changePasswordHash(UserId id, String oldHash, String newHash);
}
