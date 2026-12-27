package com.faf.jiggly.pocket.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.UUID;

/** One row of the {@code folders} table (V9__add_folders.sql). Lives only in this adapter, like DocumentJpaEntity. */
@Entity
@Table(name = "folders")
public class FolderJpaEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    /** Owner; never changes. */
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    /** Filled by the database (no star); changed only with its own UPDATE statement, like the star of a file. */
    @Column(name = "favourite", nullable = false, insertable = false, updatable = false)
    private boolean favourite;

    /** Filled by the database ({@code default now()}). */
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    /** A new folder is always an INSERT, never a merge (see UserJpaEntity). */
    @Transient
    private boolean newEntity;

    /** For JPA only. */
    protected FolderJpaEntity() {
    }

    static FolderJpaEntity newFolder(UUID id, UUID userId, String name) {
        var entity = new FolderJpaEntity();
        entity.id = id;
        entity.userId = userId;
        entity.name = name;
        entity.newEntity = true;
        return entity;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        newEntity = false;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    public String getName() {
        return name;
    }

    public boolean isFavourite() {
        return favourite;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
