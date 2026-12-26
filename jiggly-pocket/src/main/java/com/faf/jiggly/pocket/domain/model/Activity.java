package com.faf.jiggly.pocket.domain.model;

import java.time.Instant;

/** One line of "Recent activity". {@code byAdmin}: an admin did it, not the user (never says which admin). */
public record Activity(AuditEventType type, String browser, String system, boolean byAdmin, Instant createdAt) {
}
