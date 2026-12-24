package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.TestcontainersConfiguration;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.LoginAttemptRepository;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** L.1 on a real Postgres. The clock is moved by hand, so nobody has to wait. */
@SpringBootTest(properties = {
        "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jiggly.storage-dir=target/test-uploads"
})
@Import(TestcontainersConfiguration.class)
class LoginThrottleTests {

    private static final String ALICE = "alice@test.com";
    private static final String HOME = "203.0.113.7";

    @Autowired
    private LoginAttemptRepository repository;

    @Autowired
    private KeyedHash hash;

    @Autowired
    private JdbcTemplate jdbc;

    private Instant now = Instant.parse("2027-01-01T12:00:00Z");
    private LoginThrottle throttle;

    @BeforeEach
    void startClean() {
        jdbc.update("delete from login_attempts");
        throttle = new LoginThrottle(repository, hash, new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now;
            }
        });
    }

    private void allowed(int times, String email, String ip) {
        for (int i = 1; i <= times; i++) {
            assertThat(throttle.tryAttempt(email, ip)).as("attempt " + i).isEmpty();
        }
    }

    @Test
    void waitingTimeDoublesUpToFifteenMinutes() {
        allowed(5, ALICE, HOME);

        for (int minutes : List.of(1, 2, 4, 8, 15, 15)) {
            assertThat(throttle.tryAttempt(ALICE, HOME)).contains(Duration.ofMinutes(minutes));
            now = now.plus(Duration.ofMinutes(minutes)).minusSeconds(1);
            assertThat(throttle.tryAttempt(ALICE, HOME)).contains(Duration.ofSeconds(1));   // asking doesn't make it longer
            now = now.plusSeconds(1);
            allowed(1, ALICE, HOME);   // exactly one, then the next, longer block
        }
    }

    @Test
    void nobodyCanLockSomebodyElseOut() {
        allowed(5, ALICE, "198.51.100.1");
        assertThat(throttle.tryAttempt(ALICE, "198.51.100.1")).isPresent();   // the attacker waits

        allowed(1, ALICE, HOME);                                              // Alice doesn't
        allowed(1, "bob@test.com", "198.51.100.1");                           // nor another account of a shared address
    }

    @Test
    void correctPasswordStartsFromZero() {
        for (int i = 0; i < 3; i++) {
            allowed(5, ALICE, HOME);   // four typos, then the right one
            throttle.passwordWasCorrect(ALICE, HOME);
        }
        allowed(5, ALICE, HOME);
        assertThat(throttle.tryAttempt(ALICE, HOME)).isPresent();
    }

    @Test
    void emailIsTheSameHoweverItIsWritten() {
        allowed(4, ALICE, HOME);
        allowed(1, "  ALICE@Test.com ", HOME);
        assertThat(throttle.tryAttempt(ALICE, HOME)).isPresent();
    }

    @Test
    void oneSenderCanNotTryManyAccountsAndAnOwnAccountDoesNotHelp() {
        for (int i = 1; i <= 100; i++) {
            allowed(1, "victim" + i + "@test.com", HOME);
            if (i % 10 == 5) {   // logging in to the own account in between
                allowed(1, "attacker@test.com", HOME);
                throttle.passwordWasCorrect("attacker@test.com", HOME);
            }
        }
        assertThat(throttle.tryAttempt("victim101@test.com", HOME)).contains(Duration.ofMinutes(1));
        allowed(1, "victim101@test.com", "198.51.100.1");
    }

    @Test
    void manySendersCanNotGuessOnePasswordTogether() {
        for (int i = 0; i < 200; i++) {
            allowed(1, ALICE, "198.51.100." + i);
        }
        assertThat(throttle.tryAttempt(ALICE, "192.0.2.1")).contains(Duration.ofMinutes(1));
        now = now.plus(Duration.ofMinutes(1));
        allowed(1, ALICE, "192.0.2.2");
    }

    @Test
    void oneSenderAloneNeverBlocksTheWholeAccount() {
        var end = now.plus(Duration.ofDays(1));
        while (now.isBefore(end)) {   // tries as often as possible for a whole day
            throttle.tryAttempt(ALICE, "198.51.100.1");
            now = now.plusSeconds(60);
        }
        throttle.tryAttempt(ALICE, "198.51.100.1");
        allowed(1, ALICE, HOME);   // in the same moment
    }

    @Test
    void fiftyParallelGuessesGetFiveAttempts() throws Exception {
        var start = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(50)) {
            var results = new ArrayList<Future<Optional<Duration>>>();
            for (int i = 0; i < 50; i++) {
                results.add(threads.submit(() -> {
                    start.await();
                    return throttle.tryAttempt(ALICE, HOME);
                }));
            }
            start.countDown();
            int checked = 0;
            for (var result : results) {
                checked += result.get().isEmpty() ? 1 : 0;
            }
            assertThat(checked).isEqualTo(5);
        }
    }

    @Test
    void nothingReadableIsStoredAndItIsForgottenAfterADay() {
        allowed(1, ALICE, HOME);

        var rows = jdbc.queryForList("select * from login_attempts").toString();
        assertThat(rows).doesNotContain("alice").doesNotContain(HOME);
        assertThat(jdbc.queryForList("select key from login_attempts", String.class)).hasSize(3)
                .allMatch(key -> key.matches("[0-9a-f]{64}"));

        now = now.plus(Duration.ofDays(1)).plusSeconds(1);
        allowed(1, "bob@test.com", "192.0.2.1");
        assertThat(jdbc.queryForObject("select count(*) from login_attempts", Integer.class)).isEqualTo(3);   // only Bob's
    }

    @Test
    void ipv6AddressesOfOneConnectionCountAsOneSender() {
        assertThat(LoginThrottle.network("2001:db8:1:2:3:4:5:6")).isEqualTo(LoginThrottle.network("2001:db8:1:2:ffff::1"))
                .isNotEqualTo(LoginThrottle.network("2001:db8:1:3::1"));
        assertThat(LoginThrottle.network(HOME)).isEqualTo(HOME);
    }

    @Test
    void wrongCodesAreCountedOverAllRounds() {
        var alice = UserId.of(UUID.randomUUID());
        for (int i = 1; i <= 10; i++) {
            assertThat(throttle.tryCode(alice, HOME)).as("code " + i).isEmpty();
        }
        assertThat(throttle.tryCode(alice, HOME)).contains(Duration.ofMinutes(1));
        throttle.passwordWasCorrect(ALICE, HOME);   // a new round with the password doesn't help
        assertThat(throttle.tryCode(alice, HOME)).isPresent();
        assertThat(throttle.tryCode(alice, "198.51.100.1")).isEmpty();
        assertThat(throttle.tryCode(UserId.of(UUID.randomUUID()), HOME)).isEmpty();

        now = now.plus(Duration.ofMinutes(1));
        assertThat(throttle.tryCode(alice, HOME)).isEmpty();
        throttle.codeWasCorrect(alice, HOME);
        for (int i = 1; i <= 10; i++) {
            assertThat(throttle.tryCode(alice, HOME)).isEmpty();
        }
    }

    @Test
    void manySendersTogetherGet120Codes() {
        var alice = UserId.of(UUID.randomUUID());
        for (int i = 0; i < 120; i++) {
            assertThat(throttle.tryCode(alice, "198.51.100." + i)).isEmpty();
        }
        assertThat(throttle.tryCode(alice, "192.0.2.1")).contains(Duration.ofMinutes(1));
    }

    @Test
    void oneSenderAloneNeverStopsTheOwnersCodes() {
        var alice = UserId.of(UUID.randomUUID());
        for (int minute = 0; minute < 24 * 60; minute++) {
            throttle.tryCode(alice, "198.51.100.1");
            now = now.plusSeconds(60);
        }
        throttle.tryCode(alice, "198.51.100.1");
        assertThat(throttle.tryCode(alice, HOME)).isEmpty();
    }

    @Test
    void unknownEmailCostsTheSameBcryptWork() {
        var encoder = mock(PasswordEncoder.class);
        when(encoder.encode(any())).thenReturn("hash-of-nobody");
        when(encoder.matches(any(), any())).thenReturn(true);   // even then nobody is logged in
        var service = new UserService(mock(UserRepository.class), encoder);

        assertThat(service.authenticate("unknown-" + UUID.randomUUID() + "@test.com", "some-password")).isEmpty();

        verify(encoder).matches(eq("some-password"), eq("hash-of-nobody"));
    }
}
