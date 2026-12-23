package com.faf.jiggly.pocket.config;

import com.faf.jiggly.pocket.domain.usecase.FirstAdminService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Runs {@link FirstAdminService} at every start, before the web server accepts requests. If the configured values
 * can't be used, the app doesn't start. Neither the email nor the password is ever logged.
 */
@Configuration
public class FirstAdminConfig {

    private static final Logger LOG = LoggerFactory.getLogger(FirstAdminConfig.class);

    @Bean
    SmartInitializingSingleton createFirstAdmin(FirstAdminService service,
                                                @Value("${jiggly.admin.email:}") String email,
                                                @Value("${jiggly.admin.password:}") String password) {
        return () -> {
            switch (service.createIfMissing(email, password)) {
                case CREATED -> LOG.info("First admin created. JIGGLY_ADMIN_PASSWORD is not needed any more: remove it from .env");
                case ADMIN_EXISTS -> {
                    if (!password.isBlank()) {
                        LOG.warn("An admin already exists: JIGGLY_ADMIN_PASSWORD is ignored, remove it from .env");
                    }
                }
                case NOT_CONFIGURED -> LOG.info("There is no admin (JIGGLY_ADMIN_EMAIL and JIGGLY_ADMIN_PASSWORD are not set)");
                case EMAIL_TAKEN -> LOG.error("No admin created: JIGGLY_ADMIN_EMAIL belongs to an existing account, "
                        + "which is not made admin. Use another email");
            }
        };
    }
}
