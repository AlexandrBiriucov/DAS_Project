package com.faf.jiggly.pocket.domain.port;

import com.faf.jiggly.pocket.domain.model.Activity;
import com.faf.jiggly.pocket.domain.model.AuditEvent;
import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.model.SecurityEvent;
import com.faf.jiggly.pocket.domain.model.UserId;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Deliberately has no way to change an event. */
public interface AuditEventRepository {

    void add(AuditEvent event);

    void deleteOlderThan(Instant moment);

    /** Only these types, the newest events first; {@code offset} is the number of events to skip. */
    List<Activity> findByUser(UserId user, Set<AuditEventType> types, int size, long offset);

    int countByUser(UserId user, Set<AuditEventType> types);

    /** Events of all accounts, only these types, the newest first. */
    List<SecurityEvent> findByTypes(Set<AuditEventType> types, int size, long offset);

    /** Counts the events of these types since {@code moment}. */
    int countByTypes(Set<AuditEventType> types, Instant moment);
}
