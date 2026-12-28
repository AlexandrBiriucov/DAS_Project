package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.Document;
import com.faf.jiggly.pocket.domain.model.DocumentSummary;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.DocumentRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The Postgres implementation of the domain port {@link DocumentRepository}. This is the only
 * {@code DocumentRepository} bean. It only stores and loads rows: the owner check on download
 * stays in FileController, unchanged.
 */
@Component
public class DocumentRepositoryAdapter implements DocumentRepository {

    /** Name of the foreign key on (folder_id, user_id) in V9__add_folders.sql. */
    static final String FOLDER_FOREIGN_KEY = "documents_folder_of_same_owner";

    private final SpringDataDocumentRepository jpa;
    private final DocumentConverter converter;

    public DocumentRepositoryAdapter(SpringDataDocumentRepository jpa, DocumentConverter converter) {
        this.jpa = jpa;
        this.converter = converter;
    }

    @Override
    public Document save(Document document) {
        // flush now, so a constraint violation (e.g. unknown user_id) is raised here, not at a later commit
        return converter.toDomain(jpa.saveAndFlush(converter.toEntity(document)));
    }

    @Override
    public Optional<Document> findById(UUID id) {
        return jpa.findById(id).map(converter::toDomain);
    }

    /** Spring Data's deleteById runs in its own transaction, so the row is gone (committed) when this returns. */
    @Override
    public void deleteById(UUID id) {
        jpa.deleteById(id);
    }

    @Override
    public List<DocumentSummary> findByOwner(UserId owner) {
        return jpa.findByUserIdOrderByCreatedAtDescIdDesc(owner.id()).stream()
                .map(converter::toSummary)
                .toList();
    }

    @Override
    public long numberOfFiles(){
        return jpa.count();
    }

    @Override
    public Map<UUID, Long> countByOwners(List<UUID> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return jpa.countByUserIds(userIds).stream()
                .collect(Collectors.toMap(SpringDataDocumentRepository.FileCount::getUserId,
                        SpringDataDocumentRepository.FileCount::getFiles));
    }

    @Override
    public boolean setFavourite(UserId owner, UUID id, boolean favourite) {
        return jpa.setFavourite(id, owner.id(), favourite) == 1;
    }

    @Override
    public boolean rename(UserId owner, UUID id, String title) {
        return jpa.rename(id, owner.id(), title) == 1;
    }

    @Override
    public boolean removeFromFolder(UserId owner, UUID documentId) {
        return jpa.removeFromFolder(documentId, owner.id()) == 1;
    }

    @Override
    public boolean moveToFolder(UserId owner, UUID id, UUID folderId) {
        try {
            return jpa.moveToFolder(id, owner.id(), folderId) == 1;
        } catch (DataIntegrityViolationException e) {
            if (e.getCause() instanceof ConstraintViolationException violation
                    && FOLDER_FOREIGN_KEY.equalsIgnoreCase(violation.getConstraintName())) {
                return false;   // the folder was deleted at the same moment
            }
            throw e;   // anything else is a real problem
        }
    }
}
