package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.Document;
import com.faf.jiggly.pocket.domain.model.DocumentDraft;
import com.faf.jiggly.pocket.domain.model.DocumentSummary;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.DocumentRepository;
import com.faf.jiggly.pocket.domain.port.FileStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import java.util.Optional;
@Service
public class DocumentService {
    private static final Logger LOG = LoggerFactory.getLogger(DocumentService.class);

    private final DocumentRepository documentRepository;
    private final FileStorage fileStorage;

    public DocumentService(DocumentRepository documentRepository, FileStorage fileStorage) {
        this.documentRepository = documentRepository;
        this.fileStorage = fileStorage;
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

    /** Sets or removes the star of one of the owner's files. False: no such file, or somebody else's. */
    public boolean setFavourite(UserId owner, UUID id, boolean favourite) {
        return documentRepository.setFavourite(owner, id, favourite);
    }

    /** Puts one of the owner's files into one of the owner's folders. False: no such file or folder, or somebody else's. */
    public boolean moveToFolder(UserId owner, UUID id, UUID folderId) {
        return documentRepository.moveToFolder(owner, id, folderId);
    }

    /** Takes one of the owner's files out of its folder. False: no such file, or somebody else's. */
    public boolean removeFromFolder(UserId owner, UUID documentId) {
        return documentRepository.removeFromFolder(owner, documentId);
    }

    /**
     * Gives one of the owner's files a new name; the ending always stays (see {@link FileName}). False: no such file, or
     * somebody else's.
     *
     * @throws FileName.InvalidNameException the name can't be used; only for the owner, so it says nothing about other people's files
     */
    public boolean renameDocument(UserId owner, UUID id, String wantedName) {
        var document = documentRepository.findById(id).filter(d -> d.userId().equals(owner));
        if (document.isEmpty()) {
            return false;
        }
        return documentRepository.rename(owner, id, FileName.renamed(document.get().title(), wantedName));
    }

    /**
     * Deletes one of the owner's documents: first the database row, then the encrypted file.
     *
     * <p>Order: the row goes first, in its own committed transaction. From that moment the file is gone
     * for everyone (not listed, download gives 404), whatever happens next. If deleting the row fails,
     * nothing has changed and the file still works. If deleting the encrypted file fails afterwards,
     * what is left is an encrypted file nothing points to: unreadable without the key, never downloadable,
     * only wasted disk space. The other order (file first) could leave a row pointing to nothing.
     *
     * @return {@code false} if there is no such document or it belongs to someone else (the caller answers
     *         404 in both cases, like download), {@code true} once the row is deleted
     */
    public boolean deleteDocument(UserId owner, UUID documentId) {
        var document = documentRepository.findById(documentId)
                .filter(d -> d.userId().equals(owner));
        if (document.isEmpty()) {
            return false;   // not found or not yours: same answer, nothing deleted
        }

        documentRepository.deleteById(documentId);   // 1. the row (committed)

        try {
            if (!fileStorage.delete(document.get().path())) {   // 2. the encrypted file
                LOG.warn("Encrypted file was already missing for deleted document {}", documentId);
            }
        } catch (UncheckedIOException e) {
            // the row is gone, so the user's file is deleted for them; only an unreadable orphan remains
            LOG.warn("Could not remove encrypted file of deleted document {}", documentId);
        }
        return true;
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
