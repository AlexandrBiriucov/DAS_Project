package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.port.AuditEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** No Spring, no Docker. What is written when: SessionListTests, TwoFactorApiTests, RoleAccessTests. */
class AuditLogTests {

    private final AuditEventRepository repository = mock(AuditEventRepository.class);
    private final AuditLog auditLog = new AuditLog(repository, Clock.fixed(Instant.parse("2027-04-01T00:00:00Z"), ZoneOffset.UTC));

    @Test
    void eventsAreDeletedAfter90Days() {
        auditLog.add(AuditEventType.LOGOUT, Optional.empty(), Optional.empty(), "Firefox", "Windows");

        verify(repository).deleteOlderThan(Instant.parse("2027-01-01T00:00:00Z"));
    }

    @Test
    void aBrokenAuditLogDoesNotBreakTheAction() {
        doThrow(new DataAccessResourceFailureException("test")).when(repository).add(any());

        assertThatCode(() -> auditLog.add(AuditEventType.LOGIN, Optional.empty(), Optional.empty(), "Firefox", "Windows"))
                .doesNotThrowAnyException();
    }
}
