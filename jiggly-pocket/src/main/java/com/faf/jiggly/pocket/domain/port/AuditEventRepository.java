package com.faf.jiggly.pocket.domain.port;

import com.faf.jiggly.pocket.domain.model.Activity;
import com.faf.jiggly.pocket.domain.model.AuditEvent;
import com.faf.jiggly.pocket.domain.model.UserId;

import java.time.Instant;
import java.util.List;

/** Deliberately has no way to change an event. */
public interface AuditEventRepository {

    void add(AuditEvent event);

    void deleteOlderThan(Instant moment);

    /** The newest events first; {@code offset} is the number of events to skip. */
    List<Activity> findByUser(UserId user, int size, int offset);

    int countByUser(UserId user);
}
