package com.faf.jiggly.pocket.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Only {@link FolderRepositoryAdapter} uses it. All queries use bound parameters. */
interface SpringDataFolderRepository extends JpaRepository<FolderJpaEntity, UUID> {

    /** The owner is part of the condition: a user can only ever get their own folders. */
    @Query("select f from FolderJpaEntity f where f.userId = :userId order by lower(f.name)")
    List<FolderJpaEntity> findByOwner(@Param("userId") UUID userId);

    long countByUserId(UUID userId);

    // The three below return the number of changed rows: 1, or 0 if there is no such folder or it isn't this user's.

    @Modifying
    @Transactional
    @Query("update FolderJpaEntity f set f.name = :name where f.id = :id and f.userId = :userId")
    int rename(@Param("id") UUID id, @Param("userId") UUID userId, @Param("name") String name);

    @Modifying
    @Transactional
    @Query("update FolderJpaEntity f set f.favourite = :favourite where f.id = :id and f.userId = :userId")
    int setFavourite(@Param("id") UUID id, @Param("userId") UUID userId, @Param("favourite") boolean favourite);

    /** The files are not touched here: the foreign key empties their folder_id (on delete set null, V9). */
    @Modifying
    @Transactional
    @Query("delete from FolderJpaEntity f where f.id = :id and f.userId = :userId")
    int delete(@Param("id") UUID id, @Param("userId") UUID userId);
}
