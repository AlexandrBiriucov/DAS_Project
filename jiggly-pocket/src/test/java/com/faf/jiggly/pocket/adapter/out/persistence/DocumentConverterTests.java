package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.Document;
import com.faf.jiggly.pocket.domain.model.UserId;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Domain Document <-> JPA entity, without a database. */
class DocumentConverterTests {

    private static final UUID DOCUMENT_ID = UUID.randomUUID();
    private static final UUID USER_UUID = UUID.randomUUID();
    private static final String STORED_NAME = UUID.randomUUID().toString();

    private final DocumentConverter converter = new DocumentConverter();

    @Test
    void mapsEveryDomainFieldOntoTheEntity() {
        var entity = converter.toEntity(document(Optional.of("2026 filing")));

        assertThat(entity.getId()).isEqualTo(DOCUMENT_ID);
        assertThat(entity.getUserId()).isEqualTo(USER_UUID);
        assertThat(entity.getTitle()).isEqualTo("Tax return");
        assertThat(entity.getPath()).isEqualTo(STORED_NAME);
        assertThat(entity.getDescription()).isEqualTo("2026 filing");
    }

    @Test
    void emptyDescriptionBecomesNullInTheEntity() {
        var entity = converter.toEntity(document(Optional.empty()));

        assertThat(entity.getDescription()).isNull();
    }

    @Test
    void newEntityIsMarkedNewSoItIsInsertedNotMerged() {
        var entity = converter.toEntity(document(Optional.empty()));

        assertThat(entity.isNew()).isTrue();
        assertThat(entity.getCreatedAt()).as("set by the database, not by the app").isNull();
    }

    @Test
    void mapsEveryEntityFieldOntoTheDomainObject() {
        var entity = DocumentJpaEntity.newDocument(DOCUMENT_ID, USER_UUID, "Tax return", STORED_NAME, "2026 filing");

        var document = converter.toDomain(entity);

        assertThat(document.id()).isEqualTo(DOCUMENT_ID);
        assertThat(document.userId()).isEqualTo(UserId.of(USER_UUID));
        assertThat(document.title()).isEqualTo("Tax return");
        assertThat(document.path()).isEqualTo(STORED_NAME);
        assertThat(document.description()).contains("2026 filing");
    }

    @Test
    void nullDescriptionBecomesEmptyInTheDomainObject() {
        var entity = DocumentJpaEntity.newDocument(DOCUMENT_ID, USER_UUID, "Tax return", STORED_NAME, null);

        assertThat(converter.toDomain(entity).description()).isEmpty();
    }

    @Test
    void survivesARoundTripThroughTheEntity() {
        var withDescription = document(Optional.of("2026 filing"));
        var withoutDescription = document(Optional.empty());

        assertThat(converter.toDomain(converter.toEntity(withDescription))).isEqualTo(withDescription);
        assertThat(converter.toDomain(converter.toEntity(withoutDescription))).isEqualTo(withoutDescription);
    }

    private static Document document(Optional<String> description) {
        return new Document(DOCUMENT_ID, UserId.of(USER_UUID), "Tax return", STORED_NAME, description);
    }
}
