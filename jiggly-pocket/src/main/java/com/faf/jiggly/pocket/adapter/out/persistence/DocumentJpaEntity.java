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

/**
 * One row of the {@code documents} table, as Hibernate sees it. Lives only in this adapter:
 * the domain works with {@link com.faf.jiggly.pocket.domain.model.Document}, never with this class.
 * The table is created by Flyway (V1__init.sql); Hibernate only validates this mapping against it.
 */
@Entity
@Table(name = "documents")
public class DocumentJpaEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    // @Id
    //@row(nae)



    /**
     * Owner. A plain id column, not a JPA relation to {@link UserJpaEntity}: the database's foreign key
     * guarantees the user exists, and the download owner check only needs to compare ids.
     */
    @Column(name = "user_id", nullable = false)
    private UUID userId;

    /** Original file name (cleaned), shown to the owner on download. */
    @Column(name = "title", nullable = false, length = 255)
    private String title;

    /** Random UUID name of the encrypted file on disk (see EncryptedFileStore). */
    @Column(name = "path", nullable = false, length = 64, unique = true)
    private String path;

    /** null in the database = no description (Optional.empty() in the domain). */
    @Column(name = "description", length = 500)
    private String description;

    /** Filled by the database ({@code default now()}); the app never writes it. */
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    /**
     * Marked with a star. New files start without one (database default). Never written through this entity: a star is
     * set with its own UPDATE statement, so saving an old copy can't undo it.
     */
    @Column(name = "favourite", nullable = false, insertable = false, updatable = false)
    private boolean favourite;

    /**the folder id, the file can exist outside the folder so its nullabe=true */
    @Column(name = "folder_id",insertable = false, updatable = false)
    private UUID folderId;
    
    /** Ids come from the domain, so tell Spring Data a new document is an INSERT, never a merge (see UserJpaEntity). */
    @Transient
    private boolean newEntity;

    /** For JPA only. */
    protected DocumentJpaEntity() {
    }

    static DocumentJpaEntity newDocument(UUID id, UUID userId, String title, String path, String description) {
        var entity = new DocumentJpaEntity();
        entity.id = id;
        entity.userId = userId;
        entity.title = title;
        entity.path = path;
        entity.description = description;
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

    public UUID getUserId() {
        return userId;
    }

    public String getTitle() {
        return title;
    }

    public String getPath() {
        return path;
    }

    public String getDescription() {
        return description;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public boolean isFavourite() {
        return favourite;
    }

    public UUID getFolderId(){
        return folderId;
    }
}
