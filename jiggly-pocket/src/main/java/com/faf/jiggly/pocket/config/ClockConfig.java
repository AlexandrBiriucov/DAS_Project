package com.faf.jiggly.pocket.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * The one source of "now" for time-based logic (TOTP codes). Injected instead of calling Instant.now(),
 * so tests can use a fixed Clock and check codes at exact moments.
 */
@Configuration
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
