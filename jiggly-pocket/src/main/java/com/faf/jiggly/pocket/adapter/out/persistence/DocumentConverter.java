package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.Document;
import com.faf.jiggly.pocket.domain.model.DocumentSummary;
import com.faf.jiggly.pocket.domain.model.UserId;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Translates between the domain {@link Document} and the JPA {@link DocumentJpaEntity}.
 * The only non-trivial part: the domain says "maybe a description" with {@code Optional<String>},
 * the database says it with a nullable column.
 */
@Component
public class DocumentConverter {

    public DocumentJpaEntity toEntity(Document document) {
        return DocumentJpaEntity.newDocument(
                document.id(),
                document.userId().id(),
                document.title(),
                document.path(),
                document.description().orElse(null));
    }
 
    
    public Document toDomain(DocumentJpaEntity entity) {
        return new Document(
                entity.getId(),
                UserId.of(entity.getUserId()),
                entity.getTitle(),
                entity.getPath(),
                Optional.ofNullable(entity.getDescription()));
    }

    /** For lists: only what the owner may see, no path and no owner id. Needs a row loaded from the database (created_at). */
    public DocumentSummary toSummary(DocumentJpaEntity entity) {
        return new DocumentSummary(
                entity.getId(),
                entity.getTitle(),
                Optional.ofNullable(entity.getDescription()),
                entity.getCreatedAt(),
                entity.isFavourite(),
                Optional.ofNullable(entity.getFolderId()));
                
    }
}
