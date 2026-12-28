package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.usecase.FolderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** Like FileController: only for normal users, never for admins (SecurityConfig, and again here as a second layer). */
@RestController
@RequestMapping("/folders")
@PreAuthorize("hasRole('USER')")
public class FolderController {

    /** Same limit as folders.name varchar(100) in V9__add_folders.sql. */
    static final int MAX_NAME_LENGTH = 100;

    private final FolderService folderService;

    public FolderController(FolderService folderService) {
        this.folderService = folderService;
    }

    /** One entry of GET /folders, never with the owner's id. */
    public record FolderItem(String id, String name, boolean favourite, Instant createdAt) {}

    /** The logged-in user's folders, sorted by name. The owner comes from the session, never from the request. */
    @GetMapping
    public List<FolderItem> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return folderService.listFolders(user.userId()).stream()
                .map(f -> new FolderItem(f.id().toString(), f.name(), f.favourite(), f.createdAt()))
                .toList();
    }

    public record FolderRequest(
            @NotNull(message = "Name is required")
            @Size(max = MAX_NAME_LENGTH, message = "Folder name must be at most " + MAX_NAME_LENGTH + " characters")
            @Pattern.List({
                    // at least one character that isn't a space of any kind
                    @Pattern(regexp = InputRules.NOT_ONLY_SPACES, message = "Name is required"),
                    @Pattern(regexp = InputRules.FILE_NAME, message = "Name must not contain quotes, slashes or control characters")})
            String name) {}

    /** 201 with the id; 400 for a name that can't be used; 409 if the name is taken or there are too many folders. */
    @PostMapping
    public ResponseEntity<Map<String, String>> create(@AuthenticationPrincipal AuthenticatedUser user,
                                                      @Valid @RequestBody FolderRequest body) {
        try {
            var id = folderService.createFolder(user.userId(), body.name());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", id.toString()));
        } catch (FolderService.RefusedException e) {
            return conflict(e);
        }
    }

    /** 204; 400 and 409 like above; 404 for unknown and other people's folders. */
    @PutMapping("/{id}/name")
    public ResponseEntity<?> rename(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id,
                                    @Valid @RequestBody FolderRequest body) {
        try {
            return change(id, folderId -> folderService.renameFolder(user.userId(), folderId, body.name()));
        } catch (FolderService.RefusedException e) {
            return conflict(e);
        }
    }

    /** Sets or removes the star: 204, also if nothing changed; 404 like above. */
    @PutMapping("/{id}/favourite")
    public ResponseEntity<?> setFavourite(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id,
                                          @Valid @RequestBody FileController.FavouriteRequest body) {
        return change(id, folderId -> folderService.setFavourite(user.userId(), folderId, body.favourite()));
    }

    /** 204: the folder is gone, its files are in no folder any more. 404 like above. */
    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String id) {
        return change(id, folderId -> folderService.deleteFolder(user.userId(), folderId));
    }

    /** Runs the change: 204 if it worked. Unknown, invalid and other people's ids all give the same 404. */
    private static ResponseEntity<?> change(String id, Predicate<UUID> action) {
        UUID folderId;
        try {
            folderId = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return notFound();
        }
        return action.test(folderId) ? ResponseEntity.noContent().build() : notFound();
    }

    private static ResponseEntity<?> notFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Not found"));
    }

    private static ResponseEntity<Map<String, String>> conflict(FolderService.RefusedException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));   // our own fixed messages
    }
}
