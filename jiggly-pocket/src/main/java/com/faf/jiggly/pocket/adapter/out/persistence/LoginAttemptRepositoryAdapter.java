package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.port.LoginAttemptRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

/**
 * The Postgres implementation of {@link LoginAttemptRepository}. Plain SQL, because JPQL has no "insert ... on conflict";
 * all values are named parameters, never part of the SQL text.
 */
@Component
public class LoginAttemptRepositoryAdapter implements LoginAttemptRepository {

    private final JdbcClient jdbc;

    public LoginAttemptRepositoryAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One statement: Postgres locks the row, so parallel attempts are counted one after the other. */
    @Override
    public boolean count(String key, int free, int maxBlockMinutes, Instant now) {
        return jdbc.sql("""
                insert into login_attempts as a (key, attempts, last_attempt) values (:key, 1, :now)
                on conflict (key) do update set
                    attempts = a.attempts + 1,
                    last_attempt = :now,
                    blocked_until = case when a.attempts + 1 >= :free
                        then cast(:now as timestamptz)
                             + least(power(2, least(a.attempts + 1 - :free, 10)), :maxBlockMinutes) * interval '1 minute'
                        end
                where a.blocked_until is null or a.blocked_until <= :now
                """)
                .param("key", key).param("free", free).param("maxBlockMinutes", maxBlockMinutes)
                .param("now", Timestamp.from(now))
                .update() == 1;
    }

    @Override
    public Optional<Instant> blockedUntil(String key) {
        return jdbc.sql("select blocked_until from login_attempts where key = :key and blocked_until is not null")
                .param("key", key).query(Timestamp.class).optional().map(Timestamp::toInstant);
    }

    @Override
    public void reset(String key) {
        jdbc.sql("delete from login_attempts where key = :key").param("key", key).update();
    }

    @Override
    public void uncount(String key) {
        jdbc.sql("update login_attempts set attempts = greatest(attempts - 1, 0), blocked_until = null where key = :key")
                .param("key", key).update();
    }

    @Override
    public void deleteOlderThan(Instant moment) {
        jdbc.sql("delete from login_attempts where last_attempt < :moment")
                .param("moment", Timestamp.from(moment)).update();
    }
}
