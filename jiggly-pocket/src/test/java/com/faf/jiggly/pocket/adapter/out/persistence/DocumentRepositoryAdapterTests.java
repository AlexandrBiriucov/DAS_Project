package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.TestcontainersConfiguration;
import com.faf.jiggly.pocket.domain.model.Document;
import com.faf.jiggly.pocket.domain.model.DocumentSummary;
import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.DocumentRepository;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The Postgres DocumentRepository adapter, against a real (Testcontainers) Postgres.
 * Not @Transactional on purpose: every call commits, so "found again" really means read back from the database.
 * Every test creates its own user and documents with random ids, so tests don't affect each other.
 */
@SpringBootTest(properties = {
        "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jiggly.storage-dir=target/test-uploads"
})
@Import(TestcontainersConfiguration.class)
class DocumentRepositoryAdapterTests {

    /** Shape of a BCrypt hash; not a real password. */
    private static final String HASH = "$2a$10$abcdefghijklmnopqrstuvabcdefghijklmnopqrstuvabcdefghi";

    @Autowired
    private DocumentRepository documentRepository;   // the port: must be the Postgres adapter

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void theOnlyDocumentRepositoryBeanIsThePostgresAdapter() {
        assertThat(documentRepository).isInstanceOf(DocumentRepositoryAdapter.class);
    }

    @Test
    void savedDocumentIsFoundAgainByIdWithAllFields() {
        var document = document(existingUser(), Optional.of("2026 filing"));

        documentRepository.save(document);

        assertThat(documentRepository.findById(document.id())).contains(document);
    }

    @Test
    void emptyDescriptionIsStoredAsNullAndComesBackEmpty() {
        var document = document(existingUser(), Optional.empty());

        documentRepository.save(document);

        assertThat(documentRepository.findById(document.id())).contains(document);
        assertThat(jdbc.queryForObject("select description from documents where id = ?", String.class, document.id()))
                .isNull();
    }

    @Test
    void unknownIdIsNotFound() {
        assertThat(documentRepository.findById(UUID.randomUUID())).isEmpty();
    }

    @Test
    void documentOfNonExistentUserIsRejectedByTheForeignKey() {
        var orphan = document(UserId.of(UUID.randomUUID()), Optional.empty());   // no such user row

        assertThatThrownBy(() -> documentRepository.save(orphan))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(documentRepository.findById(orphan.id())).isEmpty();
    }

    @Test
    void deletingUserDeletesTheirDocumentRows() {
        var owner = existingUser();
        var first = document(owner, Optional.empty());
        var second = document(owner, Optional.of("second"));
        var otherUsersDocument = document(existingUser(), Optional.empty());
        documentRepository.save(first);
        documentRepository.save(second);
        documentRepository.save(otherUsersDocument);

        // the UserRepository port has no delete yet, so delete the row directly (parameterized)
        jdbc.update("delete from users where id = ?", owner.id());

        assertThat(documentRepository.findById(first.id())).isEmpty();
        assertThat(documentRepository.findById(second.id())).isEmpty();
        assertThat(documentRepository.findById(otherUsersDocument.id())).isPresent();   // only the owner's rows
    }

    @Test
    void findByOwnerReturnsOnlyTheOwnersDocumentsNewestFirst() {
        var owner = existingUser();
        var older = document(owner, Optional.of("older"));
        var newer = document(owner, Optional.empty());
        documentRepository.save(older);
        documentRepository.save(document(existingUser(), Optional.empty()));   // someone else's
        documentRepository.save(newer);

        var list = documentRepository.findByOwner(owner);

        assertThat(list).extracting(DocumentSummary::id).containsExactly(newer.id(), older.id());
        assertThat(list.get(0).description()).isEmpty();
        assertThat(list.get(1).description()).contains("older");
        assertThat(list.get(0).createdAt()).isAfterOrEqualTo(list.get(1).createdAt());   // set by the database
    }

    @Test
    void findByOwnerWithoutDocumentsIsEmpty() {
        assertThat(documentRepository.findByOwner(existingUser())).isEmpty();
    }

    @Test
    void deleteByIdRemovesOnlyThatRow() {
        var owner = existingUser();
        var deleted = document(owner, Optional.empty());
        var kept = document(owner, Optional.empty());
        documentRepository.save(deleted);
        documentRepository.save(kept);

        documentRepository.deleteById(deleted.id());

        assertThat(documentRepository.findById(deleted.id())).isEmpty();
        assertThat(documentRepository.findById(kept.id())).isPresent();
        assertThat(jdbc.queryForObject("select count(*) from documents where id = ?", Integer.class, deleted.id()))
                .isZero();
    }

    @Test
    void deleteByIdOfUnknownIdDoesNothing() {
        documentRepository.deleteById(UUID.randomUUID());   // no exception
    }

    private UserId existingUser() {
        var id = UserId.of(UUID.randomUUID());
        userRepository.save(new User(id, "user-" + id.asString() + "@test.com", HASH));
        return id;
    }

    private static Document document(UserId owner, Optional<String> description) {
        return new Document(UUID.randomUUID(), owner, "notes.txt", UUID.randomUUID().toString(), description);
    }
}
