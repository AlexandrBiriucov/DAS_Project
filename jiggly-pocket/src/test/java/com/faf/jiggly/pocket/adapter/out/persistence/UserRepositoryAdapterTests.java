package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.TestcontainersConfiguration;
import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import com.faf.jiggly.pocket.domain.usecase.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The Postgres UserRepository adapter, against a real (Testcontainers) Postgres.
 * Not @Transactional on purpose: every call commits, so "found again" really means read back from the database.
 * Every test uses its own random email, so tests don't affect each other.
 */
@SpringBootTest(properties = {
        "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jiggly.storage-dir=target/test-uploads"
})
@Import(TestcontainersConfiguration.class)
class UserRepositoryAdapterTests {

    /** Shape of a BCrypt hash; not a real password. */
    private static final String HASH = "$2a$10$abcdefghijklmnopqrstuvabcdefghijklmnopqrstuvabcdefghi";

    @Autowired
    private UserRepository userRepository;   // the port: must be the Postgres adapter

    @Autowired
    private UserService userService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbc;

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@test.com";
    }

    @Test
    void theOnlyUserRepositoryBeanIsThePostgresAdapter() {
        assertThat(userRepository).isInstanceOf(UserRepositoryAdapter.class);
    }

    @Test
    void savedUserIsFoundAgainByEmail() {
        var user = new User(UserId.of(UUID.randomUUID()), uniqueEmail(), HASH);

        userRepository.save(user);

        assertThat(userRepository.findByEmail(user.email())).contains(user);
        assertThat(jdbc.queryForObject("select count(*) from users where id = ?", Integer.class, user.id().id()))
                .isEqualTo(1);
    }

    @Test
    void unknownEmailIsNotFound() {
        assertThat(userRepository.findByEmail(uniqueEmail())).isEmpty();
    }

    @Test
    void duplicateEmailIsRejectedByTheDatabase() {
        var email = uniqueEmail();
        userRepository.save(new User(UserId.of(UUID.randomUUID()), email, HASH));

        // a second user (different id) with the same email: only the unique constraint can stop this
        assertThatThrownBy(() -> userRepository.save(new User(UserId.of(UUID.randomUUID()), email, HASH)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Email already registered");

        assertThat(jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, email))
                .isEqualTo(1);
    }

    @Test
    void registrationRaceEndsInEmailAlreadyRegistered() {
        // Simulates two requests that both passed the "email exists?" check before either saved:
        // the pre-check always says "not there", so only the database constraint can catch the duplicate.
        var racingRepository = new UserRepository() {
            @Override
            public User save(User user) {
                return userRepository.save(user);
            }

            @Override
            public Optional<User> findByEmail(String email) {
                return Optional.empty();
            }
        };
        var service = new UserService(racingRepository, passwordEncoder);
        var email = uniqueEmail();
        service.register(email, "supersecret123");

        // IllegalStateException is what AuthController turns into 409 "Email already registered"
        assertThatThrownBy(() -> service.register(email, "supersecret123"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Email already registered");
    }

    @Test
    void passwordColumnContainsBcryptHashNotThePassword() {
        var password = "supersecret123";
        var email = uniqueEmail();
        userService.register(email.toUpperCase(), password);   // stored normalized (lowercase)

        var stored = jdbc.queryForObject("select password_hash from users where email = ?", String.class, email);

        assertThat(stored)
                .isNotEqualTo(password)
                .doesNotContain(password)
                .matches("^\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53}$");   // BCrypt format, 60 characters
        assertThat(passwordEncoder.matches(password, stored)).isTrue();
        assertThat(userService.authenticate(email, password)).isPresent();
    }
}
