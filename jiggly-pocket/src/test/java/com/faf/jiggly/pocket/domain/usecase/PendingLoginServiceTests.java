package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.TestcontainersConfiguration;
import com.faf.jiggly.pocket.domain.port.PendingLoginRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The attempt limit on a real Postgres, without HTTP and without any session: it must hold by itself, because
 * sessions stored in a database can't be locked like sessions in memory.
 */
@SpringBootTest(properties = {
        "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jiggly.storage-dir=target/test-uploads"
})
@Import(TestcontainersConfiguration.class)
class PendingLoginServiceTests {

    @Autowired
    private PendingLoginService service;

    @Autowired
    private PendingLoginRepository repository;

    @Autowired
    private UserService userService;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID startForNewUser() {
        return service.start(userService.register("user-" + UUID.randomUUID() + "@test.com", "supersecret123").id());
    }

    private PendingLoginService serviceIn(Duration fromNow) {
        return new PendingLoginService(repository, Clock.fixed(Instant.now().plus(fromNow), ZoneOffset.UTC));
    }

    /** Runs the action 50 times at the same moment and returns how often it was true. */
    private static long timesTrueInParallel(Callable<Boolean> action) throws Exception {
        var start = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(50)) {
            var results = new ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < 50; i++) {
                results.add(threads.submit(() -> {
                    start.await();
                    return action.call();
                }));
            }
            start.countDown();
            long count = 0;
            for (var result : results) {
                count += result.get() ? 1 : 0;
            }
            return count;
        }
    }

    @Test
    void fiftyParallelGuessesGetExactlyFiveAttempts() throws Exception {
        var id = startForNewUser();

        assertThat(timesTrueInParallel(() -> service.useAttempt(id))).isEqualTo(5);

        assertThat(service.find(id)).isEmpty();
        assertThat(service.useAttempt(id)).isFalse();
    }

    @Test
    void onePendingLoginBecomesOnlyOneLogin() throws Exception {
        var id = startForNewUser();

        assertThat(timesTrueInParallel(() -> service.finish(id))).isEqualTo(1);
        assertThat(service.find(id)).isEmpty();
    }

    @Test
    void everyPendingLoginHasItsOwnAttempts() {
        var user = userService.register("user-" + UUID.randomUUID() + "@test.com", "supersecret123").id();
        var laptop = service.start(user);
        var phone = service.start(user);

        for (int i = 0; i < 5; i++) {
            assertThat(service.useAttempt(laptop)).isTrue();
        }

        assertThat(service.useAttempt(laptop)).isFalse();
        assertThat(service.find(phone)).contains(user);
        assertThat(service.useAttempt(UUID.randomUUID())).isFalse();   // unknown id
    }

    @Test
    void expiresAfterFiveMinutesAndIsCleanedUpByTheNextLogin() {
        var id = startForNewUser();
        assertThat(serviceIn(Duration.ofMinutes(4)).find(id)).isPresent();

        var later = serviceIn(Duration.ofMinutes(6));
        assertThat(later.find(id)).isEmpty();
        assertThat(later.useAttempt(id)).isFalse();

        later.start(userService.register("user-" + UUID.randomUUID() + "@test.com", "supersecret123").id());
        assertThat(jdbc.queryForObject("select count(*) from pending_logins where id = ?", Integer.class, id)).isZero();
    }
}
