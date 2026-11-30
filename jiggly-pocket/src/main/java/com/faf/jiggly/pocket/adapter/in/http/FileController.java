package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.DocumentDraft;
import com.faf.jiggly.pocket.domain.port.FileStorage;
import com.faf.jiggly.pocket.domain.usecase.DocumentService;
import com.faf.jiggly.pocket.domain.usecase.FileValidator;
import jakarta.validation.constraints.Size;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Every endpoint here requires login (enforced by SecurityConfig); the user comes from the security context. */
@RestController
@RequestMapping("/files")
public class FileController {
    /** Same limit as documents.title varchar(255) in V1__init.sql. */
    static final int MAX_TITLE_LENGTH = 255;

    private final DocumentService documentService;
    private final FileStorage fileStore;
    private final FileValidator fileValidator;

    public FileController(DocumentService documentService, FileStorage fileStore, FileValidator fileValidator) {
        this.documentService = documentService;
        this.fileStore = fileStore;
        this.fileValidator = fileValidator;
    }

    @PostMapping("/upload")
    public ResponseEntity<?> upload(@AuthenticationPrincipal AuthenticatedUser user,
                                    @RequestParam("file") MultipartFile file,
                                    @RequestParam(value = "description", required = false)
                                    @Size(max = 500, message = "Description must be at most 500 characters")
                                    String description) throws IOException {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "File is empty"));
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

        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", document.id().toString()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> download(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id) {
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

        var bytes = fileStore.read(document.get().path());   // decrypted here, only for the owner

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(document.get().title(), StandardCharsets.UTF_8).build().toString())
                .body(bytes);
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
}
