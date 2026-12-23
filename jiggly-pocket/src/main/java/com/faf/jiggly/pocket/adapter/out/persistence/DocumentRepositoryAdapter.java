package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.Document;
import com.faf.jiggly.pocket.domain.model.DocumentSummary;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.DocumentRepository;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The Postgres implementation of the domain port {@link DocumentRepository}. This is the only
 * {@code DocumentRepository} bean. It only stores and loads rows: the owner check on download
 * stays in FileController, unchanged.
 */
@Component
public class DocumentRepositoryAdapter implements DocumentRepository {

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


}
