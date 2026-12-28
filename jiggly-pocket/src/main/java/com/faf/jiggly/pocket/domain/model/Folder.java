package com.faf.jiggly.pocket.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One of the user's own folders, as it's shown in the list. Like DocumentSummary without the owner's id. */
public record Folder(UUID id, String name, boolean favourite, Instant createdAt) {
    public Folder {
        Objects.requireNonNull(id, "id is null");
        Objects.requireNonNull(name, "name is null");
        Objects.requireNonNull(createdAt, "createdAt is null");
    }
}
