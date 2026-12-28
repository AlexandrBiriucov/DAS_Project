package com.faf.jiggly.pocket.domain.model;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * What a user may see about one of their files in a list. Deliberately has no {@code path}
 * (the stored file name) and no owner id, so a list can never leak them.
 */
public record DocumentSummary(UUID id, String title, Optional<String> description, Instant createdAt, boolean favourite,Optional<UUID> folderId) {
    public DocumentSummary {
        Objects.requireNonNull(id, "id is null");
        Objects.requireNonNull(title, "title is null");
        Objects.requireNonNull(description, "description is null");
        Objects.requireNonNull(createdAt, "createdAt is null");
        Objects.requireNonNull(folderId,"folderId is null");
    }
}
