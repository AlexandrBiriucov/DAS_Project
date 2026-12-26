package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.Role;
import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import com.faf.jiggly.pocket.domain.usecase.FirstAdminService.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Every case of creating the first admin. No Spring, no Docker. */
class FirstAdminServiceTests {

    private static final String EMAIL = "admin@jiggly.local";
    private static final String PASSWORD = "test-only-admin-password";

    private final UserRepository users = mock(UserRepository.class);   // empty: no admin, no users
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);   // low cost: fast test
    private final FirstAdminService service = new FirstAdminService(users, encoder);

    @Test
    void createsTheAdminWithAHashedPassword() {
        assertThat(service.createIfMissing("  Admin@Jiggly.LOCAL ", PASSWORD)).isEqualTo(Result.CREATED);

        var saved = ArgumentCaptor.forClass(User.class);
        verify(users).save(saved.capture());
        assertThat(saved.getValue().role()).isEqualTo(Role.ADMIN);
        assertThat(saved.getValue().locked()).isFalse();
        assertThat(saved.getValue().email()).isEqualTo(EMAIL);   // normalized like every email
        assertThat(saved.getValue().passwordHash()).doesNotContain(PASSWORD);
        assertThat(encoder.matches(PASSWORD, saved.getValue().passwordHash())).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"other@jiggly.local, another-long-password", "'', ''", "not an email, short"})
    void existingAdminMeansTheValuesAreIgnored(String email, String password) {
        when(users.existsByRole(Role.ADMIN)).thenReturn(true);

        assertThat(service.createIfMissing(email, password)).isEqualTo(Result.ADMIN_EXISTS);
        verify(users, never()).save(any());
    }

    @Test
    void nothingConfiguredCreatesNothing() {
        assertThat(service.createIfMissing("", "")).isEqualTo(Result.NOT_CONFIGURED);
        verify(users, never()).save(any());
    }

    @Test
    void anExistingAccountIsNeverPromoted() {
        when(users.findByEmail(EMAIL)).thenReturn(Optional.of(new User(UserId.of(UUID.randomUUID()), EMAIL, "hash")));

        assertThat(service.createIfMissing(EMAIL, PASSWORD)).isEqualTo(Result.EMAIL_TAKEN);
        verify(users, never()).save(any());
    }

    @ParameterizedTest
    @CsvSource({"admin@jiggly.local, ''", "'', test-only-admin-password"})
    void onlyOneValueIsAnError(String email, String password) {
        assertRefused(email, password, "Set both");
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "admin@", "two words@x.com", "\"<b>\"@x.com", "admin@x.com\n"  + "evil@x.com"})
    void badEmailIsAnError(String email) {
        assertRefused(email, PASSWORD, "JIGGLY_ADMIN_EMAIL is not a valid");
    }

    @Test
    void weakOrTooLongPasswordIsAnErrorThatNeverShowsThePassword() {
        assertRefused(EMAIL, "fifteen-chars-x", "at least 16 characters");
        assertRefused(EMAIL, "x".repeat(73), "at most 72 bytes");
        assertRefused(EMAIL, "ü".repeat(40), "at most 72 bytes");   // 40 characters, but 80 bytes
    }

    private void assertRefused(String email, String password, String message) {
        assertThatThrownBy(() -> service.createIfMissing(email, password))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(message)
                .satisfies(e -> {
                    if (!password.isEmpty()) {
                        assertThat(e.getMessage()).doesNotContain(password);
                    }
                });
        verify(users, never()).save(any());
    }
}
