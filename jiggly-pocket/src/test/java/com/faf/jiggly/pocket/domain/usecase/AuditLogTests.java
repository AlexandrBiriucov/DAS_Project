package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.AuditEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
    void aHugePageNumberNeverBecomesANegativeOffset() {
        // the controllers refuse such a page already, but the calculation must not depend on them
        auditLog.securityEvents(Optional.empty(), Integer.MAX_VALUE);
        auditLog.activityOf(UserId.of(UUID.randomUUID()), Optional.empty(), Integer.MAX_VALUE);

        verify(repository).findByTypes(any(), eq(20), eq(42_949_672_940L));
        verify(repository).findByUser(any(), any(), eq(20), eq(42_949_672_940L));
    }

    @Test
    void aBrokenAuditLogDoesNotBreakTheAction() {
        doThrow(new DataAccessResourceFailureException("test")).when(repository).add(any());

        assertThatCode(() -> auditLog.add(AuditEventType.LOGIN, Optional.empty(), Optional.empty(), "Firefox", "Windows"))
                .doesNotThrowAnyException();
    }
}
