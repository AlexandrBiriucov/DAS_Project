package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class UserService {
    /** BCrypt only uses the first 72 bytes, and Spring Security rejects longer input. */
    static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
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
        return userRepository.findByEmail(normalize(email))
                .filter(user -> passwordEncoder.matches(rawPassword, user.passwordHash()));
    }

    public Optional<User> findById(UserId id) {
        return userRepository.findById(id);
    }

    /** An admin locked this account. */
    public boolean isLocked(UserId id) {
        return userRepository.findById(id).map(User::locked).orElse(false);
    }

    /** Password re-check for sensitive actions (e.g. turning 2FA off) by an already logged-in user. */
    public boolean passwordMatches(User user, String rawPassword) {
        return !tooLongForBcrypt(rawPassword) && passwordEncoder.matches(rawPassword, user.passwordHash());
    }

    private static String normalize(String email) {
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
