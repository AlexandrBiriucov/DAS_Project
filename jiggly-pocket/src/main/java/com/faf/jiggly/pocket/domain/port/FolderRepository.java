package com.faf.jiggly.pocket.domain.port;

import com.faf.jiggly.pocket.domain.model.Folder;
import com.faf.jiggly.pocket.domain.model.UserId;

import java.util.List;
import java.util.UUID;

public interface FolderRepository {

    /** All folders of this owner, sorted by name. Empty list if they have none. */
    List<Folder> findByOwner(UserId owner);

    long countByOwner(UserId owner);

    /** Stores a new folder without a star. False if this owner already has one with this name ("Photos" = "photos"). */
    boolean create(UserId owner, UUID id, String name);
}
