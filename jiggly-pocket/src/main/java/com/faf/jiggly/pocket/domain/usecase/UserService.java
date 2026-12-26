package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.Role;
import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class UserService {
    private static final Logger LOG = LoggerFactory.getLogger(UserService.class);

    /** BCrypt only uses the first 72 bytes, and Spring Security rejects longer input. */
    static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    /** Hash of a random password nobody knows, see {@link #authenticate}. */
    private final String hashOfNobody;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.hashOfNobody = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    public User register(String email, String rawPassword) {
        if (tooLongForBcrypt(rawPassword)) {
            throw new InvalidPasswordException("Password must be at most " + BCRYPT_MAX_BYTES + " bytes");
        }
        var normalizedEmail = normalize(email);

        if (userRepository.findByEmail(normalizedEmail).isPresent()) {
            throw new IllegalStateException("Email already registered");
        }

        var hash = passwordEncoder.encode(rawPassword);   // BCrypt
        return userRepository.save(new User(UserId.of(UUID.randomUUID()), normalizedEmail, hash));
    }

    public Optional<User> authenticate(String email, String rawPassword) {
        if (tooLongForBcrypt(rawPassword)) {
            return Optional.empty();   // no stored password can be this long
        }
        var user = userRepository.findByEmail(normalize(email));
        // BCrypt runs for unknown emails too: a faster answer would tell which emails have an account
        var matches = passwordEncoder.matches(rawPassword, user.map(User::passwordHash).orElse(hashOfNobody));
        return user.filter(u -> matches);
    }

    public Optional<User> findById(UserId id) {
        return userRepository.findById(id);
    }

    /** For the audit log only. Never tell a client whether an email exists. */
    public Optional<UserId> idOf(String email) {
        return userRepository.findByEmail(normalize(email)).map(User::id);
    }

    public String emailOf(UserId id) {
        return userRepository.findById(id).map(User::email).orElseThrow(() -> new IllegalStateException("User not found"));
    }

    /** An admin locked this account. */
    public boolean isLocked(UserId id) {
        return userRepository.findById(id).map(User::locked).orElse(false);
    }

    /** Password re-check for sensitive actions (e.g. turning 2FA off) by an already logged-in user. */
    public boolean passwordMatches(User user, String rawPassword) {
        return !tooLongForBcrypt(rawPassword) && passwordEncoder.matches(rawPassword, user.passwordHash());
    }

    /**
     * The rules for a new password. Says nothing about whether the current one is right: it is only compared as typed.
     *
     * @throws InvalidPasswordException the new password can't be used
     */
    public void checkNewPassword(UserId id, String currentPassword, String newPassword) {
        checkNewPassword(load(id), currentPassword, newPassword);
    }

    private static void checkNewPassword(User user, String currentPassword, String newPassword) {
        if (tooLongForBcrypt(newPassword)) {
            throw new InvalidPasswordException("Password must be at most " + BCRYPT_MAX_BYTES + " bytes");
        }
        if (user.role() == Role.ADMIN && newPassword.length() < FirstAdminService.MIN_PASSWORD_LENGTH) {
            throw new InvalidPasswordException("An admin password must have at least "
                    + FirstAdminService.MIN_PASSWORD_LENGTH + " characters");
        }
        if (newPassword.equals(currentPassword)) {
            throw new InvalidPasswordException("The new password must be different");
        }
    }

    /**
     * Returns false (and changes nothing) if the current password is wrong.
     *
     * @throws InvalidPasswordException the new password can't be used
     */
    public boolean changePassword(UserId id, String currentPassword, String newPassword) {
        var user = load(id);
        checkNewPassword(user, currentPassword, newPassword);
        if (!passwordMatches(user, currentPassword)) {
            LOG.info("Password change refused for user {}", id.asString());
            return false;
        }
        // only if the stored hash is still the one just checked: of two parallel changes, only one wins
        var changed = userRepository.changePasswordHash(id, user.passwordHash(), passwordEncoder.encode(newPassword));
        if (changed) {
            LOG.info("Password changed for user {}", id.asString());
        }
        return changed;
    }

    private User load(UserId id) {
        return userRepository.findById(id).orElseThrow(() -> new IllegalStateException("User not found"));
    }

    static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean tooLongForBcrypt(String rawPassword) {
        return rawPassword.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES;
    }

    public static class InvalidPasswordException extends RuntimeException {
        public InvalidPasswordException(String message) {
            super(message);
        }
    }
}
