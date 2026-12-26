package com.faf.jiggly.pocket.domain.port;

import com.faf.jiggly.pocket.domain.model.Document;
import com.faf.jiggly.pocket.domain.model.DocumentSummary;
import com.faf.jiggly.pocket.domain.model.UserId;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Optional;

public interface DocumentRepository {
    public Document save(Document document);
    Optional<Document> findById(UUID id);

    /** All documents of this owner, newest first. Empty list if they have none. */
    List<DocumentSummary> findByOwner(UserId owner);

    /** Deletes the row (committed when this returns). Does nothing if there is no such row. */
    void deleteById(UUID id);

        
    long numberOfFiles();

    /** Number of files of each of these users, in one query. Users without files are missing in the map. */
    Map<UUID, Long> countByOwners(List<UUID> userIds);

    /** Sets or removes the star. False if there is no such file or it belongs to somebody else. */
    boolean setFavourite(UserId owner, UUID id, boolean favourite);

    /** Changes the name. False if there is no such file or it belongs to somebody else. */
    boolean rename(UserId owner, UUID id, String title);
}
