package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.Document;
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
}
