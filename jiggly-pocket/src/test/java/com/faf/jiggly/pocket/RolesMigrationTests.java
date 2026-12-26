package com.faf.jiggly.pocket;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real upgrade: a database that is still at V2 and already has users gets V3.
 * Runs in its own Postgres schema, so the tables of the other tests aren't touched.
 */
@SpringBootTest(properties = {
        "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jiggly.storage-dir=target/test-uploads"
})
@Import(TestcontainersConfiguration.class)
class RolesMigrationTests {

    private static final String SCHEMA = "upgrade_v3";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    private void migrateTo(String version) {
        Flyway.configure().dataSource(dataSource).schemas(SCHEMA).locations("classpath:db/migration")
                .target(version).load().migrate();
    }

    @Test
    void usersFromBeforeV3BecomeNormalUnlockedUsers() {
        try {
            migrateTo("2");
            var id = UUID.randomUUID();
            jdbc.update("insert into upgrade_v3.users (id, email, password_hash) values (?, ?, ?)", id, "old@test.com", "hash");

            migrateTo("3");

            assertThat(jdbc.queryForObject("select role || ' ' || locked from upgrade_v3.users where id = ?", String.class, id))
                    .isEqualTo("USER false");
        } finally {
            jdbc.execute("drop schema if exists upgrade_v3 cascade");
        }
    }
}
