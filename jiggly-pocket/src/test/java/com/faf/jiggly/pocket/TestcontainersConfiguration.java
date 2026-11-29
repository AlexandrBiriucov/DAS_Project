package com.faf.jiggly.pocket;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Shared test setup: every {@code @SpringBootTest} imports this, so it runs against a real,
 * throw-away Postgres in Docker (same image as in compose.yaml) instead of a fake database.
 *
 * {@code @ServiceConnection} makes Spring Boot point the datasource at this container
 * (random port, generated credentials), overriding spring.datasource.* from application.yaml.
 * Flyway then runs the real migrations on it at startup. Requires Docker to be running.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:17-alpine");
    }
}
