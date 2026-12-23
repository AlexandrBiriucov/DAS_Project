package com.faf.jiggly.pocket;

import com.faf.jiggly.pocket.domain.model.Role;
import com.faf.jiggly.pocket.domain.usecase.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** The whole way: configuration values → app starts → the admin is in the database and can log in. */
@SpringBootTest(properties = {
        "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jiggly.storage-dir=target/test-uploads",
        "jiggly.admin.email=admin@jiggly.local",
        "jiggly.admin.password=test-only-admin-password"
})
@Import(TestcontainersConfiguration.class)
class FirstAdminStartupTests {

    @Autowired
    private UserService userService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @Qualifier("createFirstAdmin")
    private SmartInitializingSingleton createFirstAdmin;

    @Test
    void adminExistsAfterTheStartAndTheNextStartAddsNoSecondOne() {
        var admin = userService.authenticate("admin@jiggly.local", "test-only-admin-password").orElseThrow();
        assertThat(admin.role()).isEqualTo(Role.ADMIN);
        assertThat(admin.passwordHash()).startsWith("$2").doesNotContain("test-only-admin-password");

        createFirstAdmin.afterSingletonsInstantiated();   // what the next start does

        assertThat(jdbc.queryForObject("select count(*) from users where role = 'ADMIN'", Integer.class)).isEqualTo(1);
    }
}
