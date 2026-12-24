package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.TestcontainersConfiguration;
import com.faf.jiggly.pocket.domain.model.Role;
import com.faf.jiggly.pocket.domain.model.TwoFactor;
import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.model.UserPage;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import com.faf.jiggly.pocket.domain.usecase.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.OptionalLong;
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
    private SpringDataUserRepository jpa;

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
            public UserPage findPage(String search, int page, int size) {
                return userRepository.findPage(search, page, size);
            }

            @Override
            public boolean setLocked(UserId id, boolean locked) {
                return userRepository.setLocked(id, locked);
            }

            @Override
            public boolean changePasswordHash(UserId id, String oldHash, String newHash) {
                return userRepository.changePasswordHash(id, oldHash, newHash);
            }

            @Override
            public long countLocked() {
                
                return userRepository.countLocked();
            }

            @Override
            public long countTwoFactor() {
                
                return userRepository.countTwoFactor();
            }


            @Override
            public long countUsers() {
                
                return userRepository.countUsers();
            }
            @Override
            public User save(User user) {
                return userRepository.save(user);
            }

            @Override
            public Optional<User> findByEmail(String email) {
                return Optional.empty();
            }

            @Override
            public Optional<User> findById(UserId id) {
                return userRepository.findById(id);
            }

            @Override
            public boolean existsByRole(Role role) {
                return userRepository.existsByRole(role);
            }

            @Override
            public void updateTwoFactor(UserId id, TwoFactor twoFactor) {
                userRepository.updateTwoFactor(id, twoFactor);
            }

            @Override
            public boolean acceptTimeStepIfNewer(UserId id, long step) {
                return userRepository.acceptTimeStepIfNewer(id, step);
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

    // ---------- 2FA columns (V2__add_totp.sql) ----------

    @Test
    void newUserHas2faOffInTheDatabase() {
        var user = userService.register(uniqueEmail(), "supersecret123");

        var row = jdbc.queryForMap(
                "select totp_secret, totp_enabled, totp_pending_secret, totp_last_step from users where id = ?",
                user.id().id());

        assertThat(row.get("totp_enabled")).isEqualTo(false);
        assertThat(row.get("totp_secret")).isNull();
        assertThat(row.get("totp_pending_secret")).isNull();
        assertThat(row.get("totp_last_step")).isNull();
        assertThat(userRepository.findByEmail(user.email()).orElseThrow().twoFactor()).isEqualTo(TwoFactor.off());
    }

    @Test
    void userFromBeforeV2LoadsWith2faOff() {
        // a row written with only the V1 columns, like every user that existed before the migration
        var id = UUID.randomUUID();
        var email = uniqueEmail();
        jdbc.update("insert into users (id, email, password_hash) values (?, ?, ?)", id, email, HASH);

        var loaded = userRepository.findByEmail(email).orElseThrow();

        assertThat(loaded).isEqualTo(new User(UserId.of(id), email, HASH));
        assertThat(loaded.twoFactor()).isEqualTo(TwoFactor.off());
    }

    @Test
    void twoFactorStateIsStoredAndReadBack() {
        // placeholder values in the stored shape (Base64 of IV + ciphertext); real encryption comes in 2FA.2
        var twoFactor = new TwoFactor(Optional.of("c2VjcmV0LWNpcGhlcnRleHQ="), true,
                Optional.of("cGVuZGluZy1jaXBoZXJ0ZXh0"), OptionalLong.of(59_000_000L));
        var user = new User(UserId.of(UUID.randomUUID()), uniqueEmail(), HASH, twoFactor, Role.USER, false);

        userRepository.save(user);

        assertThat(userRepository.findByEmail(user.email())).contains(user);
    }

    @Test
    void databaseRejects2faEnabledWithoutSecret() {
        // the domain record already refuses this; the CHECK constraint is the safety net behind it
        assertThatThrownBy(() -> jdbc.update(
                "insert into users (id, email, password_hash, totp_enabled) values (?, ?, ?, true)",
                UUID.randomUUID(), uniqueEmail(), HASH))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> new TwoFactor(Optional.empty(), true, Optional.empty(), OptionalLong.empty()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void timeStepIsAcceptedOnlyIfNewer() {
        var user = userService.register(uniqueEmail(), "supersecret123");   // totp_last_step is null

        assertThat(userRepository.acceptTimeStepIfNewer(user.id(), 100)).isTrue();    // first code
        assertThat(userRepository.acceptTimeStepIfNewer(user.id(), 100)).isFalse();   // same step again: replay
        assertThat(userRepository.acceptTimeStepIfNewer(user.id(), 99)).isFalse();    // older step
        assertThat(userRepository.acceptTimeStepIfNewer(user.id(), 101)).isTrue();    // next step
        assertThat(jdbc.queryForObject("select totp_last_step from users where id = ?", Long.class, user.id().id()))
                .isEqualTo(101L);
    }

    // ---------- role and lock (V3__add_roles.sql) ----------

    @Test
    void registrationAlwaysCreatesANormalUnlockedUser() {
        var user = userService.register(uniqueEmail(), "supersecret123");

        var loaded = userRepository.findById(user.id()).orElseThrow();
        assertThat(loaded.role()).isEqualTo(Role.USER);
        assertThat(loaded.locked()).isFalse();
    }

    @Test
    void roleAndLockAreStoredAndReadBack() {
        var admin = new User(UserId.of(UUID.randomUUID()), uniqueEmail(), HASH, TwoFactor.off(), Role.ADMIN, true);

        userRepository.save(admin);

        assertThat(userRepository.findById(admin.id())).contains(admin);
        assertThat(userRepository.existsByRole(Role.ADMIN)).isTrue();
        assertThat(jdbc.queryForObject("select role from users where id = ?", String.class, admin.id().id()))
                .isEqualTo("ADMIN");   // stored as text, not as a number
    }

    @Test
    void lockChangesOnlyTheLockAndNeverAnAdmin() {
        var twoFactor = new TwoFactor(Optional.of("c2VjcmV0"), true, Optional.empty(), OptionalLong.of(5L));
        var user = new User(UserId.of(UUID.randomUUID()), uniqueEmail(), HASH, twoFactor, Role.USER, false);
        var admin = new User(UserId.of(UUID.randomUUID()), uniqueEmail(), HASH, TwoFactor.off(), Role.ADMIN, false);
        userRepository.save(user);
        userRepository.save(admin);

        assertThat(userRepository.setLocked(user.id(), true)).isTrue();
        assertThat(userRepository.findById(user.id()))
                .contains(new User(user.id(), user.email(), HASH, twoFactor, Role.USER, true));
        assertThat(userRepository.setLocked(user.id(), false)).isTrue();
        assertThat(userRepository.findById(user.id())).contains(user);

        assertThat(userRepository.setLocked(admin.id(), true)).isFalse();   // refused by the query itself
        assertThat(userRepository.findById(admin.id())).contains(admin);
        assertThat(userRepository.setLocked(UserId.of(UUID.randomUUID()), true)).isFalse();
    }

    @Test
    void savingAnOldCopyOfTheUserNeverUndoesALock() {
        var user = userService.register(uniqueEmail(), "supersecret123");
        var oldCopy = jpa.findById(user.id().id()).orElseThrow();   // loaded before the lock: locked = false

        jdbc.update("update users set locked = true, role = 'ADMIN' where id = ?", user.id().id());
        oldCopy.updateTwoFactor("c2VjcmV0", true, null, 5L);
        jpa.saveAndFlush(oldCopy);

        var loaded = userRepository.findById(user.id()).orElseThrow();
        assertThat(loaded.locked()).isTrue();
        assertThat(loaded.role()).isEqualTo(Role.ADMIN);
        assertThat(loaded.twoFactor().enabled()).isTrue();   // the 2FA change itself was written
    }

    @Test
    void savingAnOldCopyOfTheUserNeverBringsBackTheOldPassword() {
        var user = userService.register(uniqueEmail(), "supersecret123");
        var oldCopy = jpa.findById(user.id().id()).orElseThrow();   // e.g. a 2FA change that started before

        assertThat(userService.changePassword(user.id(), "supersecret123", "a-new-password")).isTrue();
        oldCopy.updateTwoFactor(null, false, "cGVuZGluZw==", null);
        jpa.saveAndFlush(oldCopy);

        assertThat(userService.authenticate(user.email(), "a-new-password")).isPresent();
        assertThat(userService.authenticate(user.email(), "supersecret123")).isEmpty();
    }

    @Test
    void passwordHashIsChangedOnlyIfItIsStillTheCheckedOne() {
        var user = userService.register(uniqueEmail(), "supersecret123");

        assertThat(userRepository.changePasswordHash(user.id(), HASH, "new")).isFalse();
        assertThat(userRepository.changePasswordHash(user.id(), user.passwordHash(), HASH)).isTrue();
        assertThat(userRepository.findById(user.id()).orElseThrow().passwordHash()).isEqualTo(HASH);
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
