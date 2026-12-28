package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.model.DocumentDraft;
import com.faf.jiggly.pocket.domain.port.FileStorage;
import com.faf.jiggly.pocket.domain.usecase.DocumentService;
import com.faf.jiggly.pocket.domain.usecase.FileName;
import com.faf.jiggly.pocket.domain.usecase.FileValidator;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Every endpoint here is for normal users only, never for admins (SecurityConfig, and again here as a second layer).
 * The user comes from the security context.
 */
@RestController
@RequestMapping("/files")
@PreAuthorize("hasRole('USER')")
public class FileController {
    private static final Logger LOG = LoggerFactory.getLogger(FileController.class);

    /** Same limit as documents.title varchar(255) in V1__init.sql. */
    static final int MAX_TITLE_LENGTH = 255;

    private final DocumentService documentService;
    private final FileStorage fileStore;
    private final FileValidator fileValidator;
    private final AuditTrail auditTrail;

    public FileController(DocumentService documentService, FileStorage fileStore, FileValidator fileValidator,
                          AuditTrail auditTrail) {
        this.documentService = documentService;
        this.fileStore = fileStore;
        this.fileValidator = fileValidator;
        this.auditTrail = auditTrail;
    }

    /**
     * One entry of GET /files. Only these six fields are ever sent: never {@code path} (the stored
     * file name) or the owner id. {@code description} is always present, {@code null} when there is none.
     */
    public record FileListItem(String id, String title, String description, Instant createdAt, boolean favourite,String folderId) {}

    /** The logged-in user's files, newest first. The owner comes from the session, never from the request. */
    @GetMapping
    public List<FileListItem> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return documentService.listDocuments(user.userId()).stream()
                .map(d -> new FileListItem(d.id().toString(), d.title(), d.description().orElse(null), d.createdAt(), d.favourite(),d.folderId().map(UUID::toString).orElse(null)))
                .toList();
    }

    @PostMapping("/upload")
    public ResponseEntity<?> upload(@AuthenticationPrincipal AuthenticatedUser user,
                                    @RequestParam("file") MultipartFile file,
                                    @RequestParam(value = "description", required = false)
                                    @Size(max = 500, message = "Description must be at most 500 characters")
                                    @Pattern(regexp = InputRules.NO_CONTROL_CHARS,
                                            message = "Description must not contain control characters")
                                    String description,
                                    HttpServletRequest request) throws IOException {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "File is empty"));
        }

        if (InputRules.isUnsafeFileName(file.getOriginalFilename())) {
            // e.g. a NUL byte (Postgres would refuse it) or a quote (breaks the header): reject before anything is stored
            return ResponseEntity.badRequest().body(Map.of("error", "File name must not contain control characters or quotes"));
        }
        var title = cleanFilename(file.getOriginalFilename());
        if (title.length() > MAX_TITLE_LENGTH) {
            // checked before anything is stored, so a too-long name can't leave an orphaned encrypted file
            return ResponseEntity.badRequest().body(Map.of("error",
                    "File name must be at most " + MAX_TITLE_LENGTH + " characters"));
        }
        var bytes = file.getBytes();

        fileValidator.validate(title, bytes);        // checks the real type and size; errors -> GlobalExceptionHandler

        var storedName = fileStore.store(bytes);     // encrypted before it touches the disk

        var draft = DocumentDraft.builder()
                .userId(user.userId())
                .title(title)
                .description(Optional.ofNullable(description))
                .build();
        var document = documentService.saveDocument(draft, storedName);
        auditTrail.add(AuditEventType.FILE_UPLOADED, user.userId(), request);

        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", document.id().toString()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> download(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id,
                                      HttpServletRequest request) {
        UUID documentId;
        try {
            documentId = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return notFound();
        }

        var document = documentService.findById(documentId);
        if (document.isEmpty() || !document.get().userId().equals(user.userId())) {
            // same answer for "doesn't exist" and "not yours", so nobody can probe for other users' ids
            return notFound();
        }

        byte[] bytes;
        try {
            bytes = fileStore.read(document.get().path());   // decrypted here, only for the owner
        } catch (UncheckedIOException e) {
            if (!(e.getCause() instanceof NoSuchFileException)) {
                throw e;   // any other I/O problem: generic 500 from GlobalExceptionHandler
            }
            // the record exists but the encrypted file doesn't (e.g. created by a local run, file not in
            // the Docker volume): tell the client "not found", log only the document id
            LOG.warn("Encrypted file missing for document {}", documentId);
            return notFound();
        }

        auditTrail.add(AuditEventType.FILE_DOWNLOADED, user.userId(), request);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(document.get().title(), StandardCharsets.UTF_8).build().toString())
                .body(bytes);
    }

    /**
     * Deletes one of the logged-in user's files (row and encrypted file, see DocumentService).
     * CSRF-protected like every non-GET request. "Not found", "not yours" and an invalid id all give
     * the same 404 as download, so nobody can probe for other users' ids.
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id,
                                    HttpServletRequest request) {
        UUID documentId;
        try {
            documentId = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return notFound();
        }
        if (!documentService.deleteDocument(user.userId(), documentId)) {
            return notFound();
        }
        auditTrail.add(AuditEventType.FILE_DELETED, user.userId(), request);
        return ResponseEntity.noContent().build();
    }

    /** Only the name: the server adds the ending of the old name itself, so there is no way to change it. */
    public record RenameRequest(
            @NotBlank(message = "Name is required")
            @Size(max = MAX_TITLE_LENGTH, message = "File name must be at most " + MAX_TITLE_LENGTH + " characters")
            @Pattern(regexp = InputRules.FILE_NAME, message = "Name must not contain quotes, slashes or control characters")
            String name) {}

    /** 204; 400 for a name that can't be used; same 404 as download for unknown and other people's files. */
    @PutMapping("/{id}/name")
    public ResponseEntity<?> rename(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id,
                                    @Valid @RequestBody RenameRequest body, HttpServletRequest request) {
        UUID documentId;
        try {
            documentId = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return notFound();
        }
        try {
            if (!documentService.renameDocument(user.userId(), documentId, body.name())) {
                return notFound();
            }
        } catch (FileName.InvalidNameException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));   // our own fixed messages
        }
        auditTrail.add(AuditEventType.FILE_RENAMED, user.userId(), request);
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<Map<String, String>> notFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Not found"));
    }

    private static String cleanFilename(String original) {
        if (original == null || original.isBlank()) {
            return "unnamed";
        }
        // keep only the last part, in case the client sent a path
        var name = original.substring(Math.max(original.lastIndexOf('/'), original.lastIndexOf('\\')) + 1);
        return name.isBlank() ? "unnamed" : name;
    }

    /** {@code Boolean}, not {@code boolean}: a missing value must be a 400, not silently "false". */
    public record FavouriteRequest(@NotNull(message = "favourite is required") Boolean favourite) {}

    /** Sets or removes the star: 204, also if nothing changed. Same 404 as download for unknown and other people's files. */
    @PutMapping("/{id}/favourite")
    public ResponseEntity<?> setFavourite(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id,
                                          @Valid @RequestBody FavouriteRequest request) {
        UUID documentId;
        try {
            documentId = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return notFound();
        }
        if (!documentService.setFavourite(user.userId(), documentId, request.favourite())) {
            return notFound();
        }
        return ResponseEntity.noContent().build();
    }

    /** A {@code String}, not a {@code UUID}: an invalid id gets the same 404 as an unknown one. */
    public record FolderRequest(@NotNull(message = "folderId is required") String folderId) {}

    /** Puts the file into a folder: 204. The same 404 whether the file or the folder is unknown or somebody else's. */
    @PutMapping("/{id}/folder")
    public ResponseEntity<?> moveToFolder(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id,
                                          @Valid @RequestBody FolderRequest request) {
        UUID documentId;
        UUID folderId;
        try {
            documentId = UUID.fromString(id);
            folderId = UUID.fromString(request.folderId());
        } catch (IllegalArgumentException e) {
            return notFound();
        }
        if (!documentService.moveToFolder(user.userId(), documentId, folderId)) {
            return notFound();
        }
        return ResponseEntity.noContent().build();
    }

    /** Takes the file out of its folder: 204, also if it was in none. The file itself stays. */
    @DeleteMapping("/{id}/folder")
    public ResponseEntity<?> removeFromFolder(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id) {
        UUID documentId;
        try {
            documentId = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return notFound();
        }
        if (!documentService.removeFromFolder(user.userId(), documentId)) {
            return notFound();
        }
        return ResponseEntity.noContent().build();
    }

}
