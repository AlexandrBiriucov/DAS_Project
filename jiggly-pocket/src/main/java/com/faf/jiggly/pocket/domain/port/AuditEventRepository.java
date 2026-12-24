package com.faf.jiggly.pocket.domain.port;

import com.faf.jiggly.pocket.domain.model.AuditEvent;

import java.time.Instant;

/** Deliberately has no way to change an event. */
public interface AuditEventRepository {

    void add(AuditEvent event);

    void deleteOlderThan(Instant moment);
}
