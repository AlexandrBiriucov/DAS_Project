package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.Role;
import com.faf.jiggly.pocket.domain.model.TwoFactor;
import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Creates the first admin from values that only the person running the server can set.
 * There is no other way to become an admin: registration always creates normal users.
 */
@Service
public class FirstAdminService {

    /** Stricter than for normal users (8): this account manages all others. */
    static final int MIN_PASSWORD_LENGTH = 16;
    static final int MAX_EMAIL_LENGTH = 254;

    /** Plain addresses only, so the admin can also log in through the web form. */
    private static final Pattern EMAIL = Pattern.compile("[a-z0-9._%+-]+@[a-z0-9.-]+");

    public enum Result {
        CREATED,
        /** There is an admin already: the values are ignored, whatever they are. */
        ADMIN_EXISTS,
        NOT_CONFIGURED,
        /** The email belongs to an existing account. It is never promoted: anyone could have registered it. */
        EMAIL_TAKEN
    }

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public FirstAdminService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * @param email    empty if not configured
     * @param password empty if not configured
     * @throws IllegalStateException the values can't be used; the message says why, never the values themselves
     */
    public Result createIfMissing(String email, String password) {
        if (userRepository.existsByRole(Role.ADMIN)) {
            return Result.ADMIN_EXISTS;
        }
        if (email.isBlank() && password.isBlank()) {
            return Result.NOT_CONFIGURED;
        }
        if (email.isBlank() || password.isBlank()) {
            throw new IllegalStateException("Set both JIGGLY_ADMIN_EMAIL and JIGGLY_ADMIN_PASSWORD, or neither");
        }
        var normalizedEmail = email.trim().toLowerCase(Locale.ROOT);   // the same form as in UserService
        if (normalizedEmail.length() > MAX_EMAIL_LENGTH || !EMAIL.matcher(normalizedEmail).matches()) {
            throw new IllegalStateException("JIGGLY_ADMIN_EMAIL is not a valid email address");
        }
        if (password.length() < MIN_PASSWORD_LENGTH
                || password.getBytes(StandardCharsets.UTF_8).length > UserService.BCRYPT_MAX_BYTES) {
            throw new IllegalStateException("JIGGLY_ADMIN_PASSWORD must have at least " + MIN_PASSWORD_LENGTH
                    + " characters and at most " + UserService.BCRYPT_MAX_BYTES + " bytes");
        }
        if (userRepository.findByEmail(normalizedEmail).isPresent()) {
            return Result.EMAIL_TAKEN;
        }
        userRepository.save(new User(UserId.of(UUID.randomUUID()), normalizedEmail,
                passwordEncoder.encode(password), TwoFactor.off(), Role.ADMIN, false));
        return Result.CREATED;
    }
}
