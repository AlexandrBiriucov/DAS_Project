package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.Document;
import com.faf.jiggly.pocket.domain.model.DocumentDraft;
import com.faf.jiggly.pocket.domain.model.DocumentSummary;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.DocumentRepository;
import com.faf.jiggly.pocket.domain.port.FileStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DocumentServiceTests {

    private static final UserId USER_ID = UserId.of(UUID.randomUUID());

    @Mock
    private DocumentRepository documentRepository;

    @Mock
    private FileStorage fileStorage;

    @InjectMocks
    private DocumentService documentService;

    @Captor
    private ArgumentCaptor<Document> documentCaptor;

    @Test
    void savesDocumentCarryingOverEveryDraftField() {
        // GIVEN
        var draft = DocumentDraft.builder()
                .userId(USER_ID)
                .title("Tax return")
                .description(Optional.of("2026 filing"))
                .build();
        when(documentRepository.save(any(Document.class))).thenAnswer(call -> call.getArgument(0));

        // WHEN
        documentService.saveDocument(draft);

        // THEN
        verify(documentRepository).save(documentCaptor.capture());
        assertThat(documentCaptor.getValue())
                .extracting(Document::userId, Document::title, Document::description)
                .containsExactly(USER_ID, "Tax return", Optional.of("2026 filing"));
    }

    @Test
    void keepsDescriptionEmptyWhenTheDraftHasNone() {
        // GIVEN
        when(documentRepository.save(any(Document.class))).thenAnswer(call -> call.getArgument(0));

        // WHEN
        documentService.saveDocument(DocumentDraft.builder()
                .userId(USER_ID)
                .title("No description")
                .description(Optional.empty())
                .build());

        // THEN
        verify(documentRepository).save(documentCaptor.capture());
        assertThat(documentCaptor.getValue().description()).isEmpty();
    }

    @Test
    void assignsAnIdToTheSavedDocument() {
        // GIVEN
        when(documentRepository.save(any(Document.class))).thenAnswer(call -> call.getArgument(0));

        // WHEN
        documentService.saveDocument(DocumentDraft.builder()
                .userId(USER_ID)
                .title("Tax return")
                .description(Optional.empty())
                .build());

        // THEN
        verify(documentRepository).save(documentCaptor.capture());
        assertThat(documentCaptor.getValue().id()).isNotNull();
        assertThat(documentCaptor.getValue().path()).startsWith("/documents/");
    }

    @Test
    void givesEachSavedDocumentItsOwnIdAndPath() {
        // GIVEN
        when(documentRepository.save(any(Document.class))).thenAnswer(call -> call.getArgument(0));

        // WHEN
        var first = documentService.saveDocument(DocumentDraft.builder()
                .userId(USER_ID)
                .title("First")
                .description(Optional.empty())
                .build());
        var second = documentService.saveDocument(DocumentDraft.builder()
                .userId(USER_ID)
                .title("Second")
                .description(Optional.empty())
                .build());

        // THEN
        assertThat(first.id()).isNotEqualTo(second.id());
        assertThat(first.path()).isNotEqualTo(second.path());
    }

    @Test
    void returnsWhatTheRepositoryPersisted() {
        // GIVEN
        var persisted = Document.builder()
                .id(UUID.randomUUID())
                .userId(USER_ID)
                .title("Whatever the repository decided")
                .path("/documents/" + UUID.randomUUID())
                .description(Optional.empty())
                .build();
        when(documentRepository.save(any(Document.class))).thenReturn(persisted);

        // WHEN
        var saved = documentService.saveDocument(DocumentDraft.builder()
                .userId(USER_ID)
                .title("Tax return")
                .description(Optional.empty())
                .build());

        // THEN
        assertThat(saved).isSameAs(persisted);
    }

    @Test
    void listsTheGivenOwnersDocumentsFromTheRepository() {
        // GIVEN
        var summary = new DocumentSummary(UUID.randomUUID(), "Tax return", Optional.empty(), Instant.now(), false, Optional.empty());
        when(documentRepository.findByOwner(USER_ID)).thenReturn(List.of(summary));

        // WHEN
        var list = documentService.listDocuments(USER_ID);

        // THEN
        assertThat(list).containsExactly(summary);
        verify(documentRepository).findByOwner(USER_ID);
    }

    private static Document storedDocument(UserId owner) {
        return new Document(UUID.randomUUID(), owner, "notes.txt", UUID.randomUUID().toString(), Optional.empty());
    }

    @Test
    void deletesTheRowFirstAndThenTheEncryptedFile() {
        // GIVEN
        var document = storedDocument(USER_ID);
        when(documentRepository.findById(document.id())).thenReturn(Optional.of(document));
        when(fileStorage.delete(document.path())).thenReturn(true);

        // WHEN
        var deleted = documentService.deleteDocument(USER_ID, document.id());

        // THEN
        assertThat(deleted).isTrue();
        var order = inOrder(documentRepository, fileStorage);
        order.verify(documentRepository).deleteById(document.id());
        order.verify(fileStorage).delete(document.path());
    }

    @Test
    void deletesNothingForSomeoneElsesDocument() {
        // GIVEN
        var document = storedDocument(UserId.of(UUID.randomUUID()));
        when(documentRepository.findById(document.id())).thenReturn(Optional.of(document));

        // WHEN
        var deleted = documentService.deleteDocument(USER_ID, document.id());

        // THEN
        assertThat(deleted).isFalse();
        verify(documentRepository, never()).deleteById(any());
        verifyNoInteractions(fileStorage);
    }

    @Test
    void deletesNothingForAnUnknownId() {
        // GIVEN
        var id = UUID.randomUUID();
        when(documentRepository.findById(id)).thenReturn(Optional.empty());

        // WHEN / THEN
        assertThat(documentService.deleteDocument(USER_ID, id)).isFalse();
        verify(documentRepository, never()).deleteById(any());
        verifyNoInteractions(fileStorage);
    }

    @Test
    void stillCountsAsDeletedWhenTheEncryptedFileCannotBeRemoved() {
        // GIVEN: the row is deleted, then removing the file fails
        var document = storedDocument(USER_ID);
        when(documentRepository.findById(document.id())).thenReturn(Optional.of(document));
        when(fileStorage.delete(document.path())).thenThrow(new UncheckedIOException(new IOException("disk")));

        // WHEN / THEN: the user's file is gone for them (no row), only an unreadable orphan is left
        assertThat(documentService.deleteDocument(USER_ID, document.id())).isTrue();
        verify(documentRepository).deleteById(document.id());
    }

    @Test
    void rejectsANullDraft() {
        // WHEN / THEN
        assertThatNullPointerException().isThrownBy(() -> documentService.saveDocument(null));
    }
}
