package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.Document;
import com.faf.jiggly.pocket.domain.model.DocumentDraft;
import com.faf.jiggly.pocket.domain.model.DocumentSummary;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.DocumentRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;
import java.util.Optional;
@Service
public class DocumentService {
    private final DocumentRepository documentRepository;

    public DocumentService(DocumentRepository documentRepository) {
        this.documentRepository = documentRepository;
    }

    public Document saveDocument(DocumentDraft document) {
        return saveDocument(document, "/documents/" + UUID.randomUUID());
    }

    public Document saveDocument(DocumentDraft document, String path) {
        return documentRepository.save(toDocument(document, path));
    }

    public Optional<Document> findById(UUID id) {
        return documentRepository.findById(id);
    }

    /** The owner's files, newest first. The caller passes the logged-in user, never an id from the request. */
    public List<DocumentSummary> listDocuments(UserId owner) {
        return documentRepository.findByOwner(owner);
    }

    private Document toDocument(DocumentDraft document, String path) {
        return Document.builder()
                .id(UUID.randomUUID())
                .userId(document.userId())
                .title(document.title())
                .description(document.description())
                .path(path)
                .build();
    }
}