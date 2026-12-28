package com.faf.jiggly.pocket.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Spring Data writes the implementation at startup. {@code findById} and {@code saveAndFlush} come from
 * {@link JpaRepository}; all queries use bound parameters (no SQL is built from strings).
 * Package-private: only {@link DocumentRepositoryAdapter} uses it; the rest of the app goes through the port.
 */
interface SpringDataDocumentRepository extends JpaRepository<DocumentJpaEntity, UUID> {

    /**
     * Derived query: Spring Data reads the method name and runs
     * {@code select ... from documents where user_id = ? order by created_at desc, id desc}
     * with the owner id as a bound parameter. {@code id} only breaks ties between equal timestamps.
     */
    List<DocumentJpaEntity> findByUserIdOrderByCreatedAtDescIdDesc(UUID userId);

    /** One row of {@link #countByUserIds}: a user and their number of files. */
    interface FileCount {
        UUID getUserId();

        long getFiles();
    }


    /** One query for all given users, instead of one per user (N+1). Parameterized JPQL, never concatenated. */
    @Query("select d.userId as userId, count(d) as files from DocumentJpaEntity d "
            + "where d.userId in :userIds group by d.userId")
    List<FileCount> countByUserIds(@Param("userIds") Collection<UUID> userIds);

    /**
     * Changes only the star. The owner is part of the condition, so nobody can change somebody else's file.
     * Returns the number of changed rows: 1, or 0 if there is no such file or it isn't this user's.
     */
    @Modifying
    @Transactional
    @Query("update DocumentJpaEntity d set d.favourite = :favourite where d.id = :id and d.userId = :userId")
    int setFavourite(@Param("id") UUID id, @Param("userId") UUID userId, @Param("favourite") boolean favourite);

    /** Changes only the name shown to the user, same condition as above. The encrypted file keeps its random name. */
    @Modifying
    @Transactional
    @Query("update DocumentJpaEntity d set d.title = :title where d.id = :id and d.userId = :userId")
    int rename(@Param("id") UUID id, @Param("userId") UUID userId, @Param("title") String title);

    /**
     * Two ids come from the user, so both are checked: the file and the folder must belong to them.
     * Returns 1, or 0 if one of them doesn't exist or isn't this user's.
     */
    @Modifying
    @Transactional
    @Query("update DocumentJpaEntity d set d.folderId = :folderId where d.id = :id and d.userId = :userId "
            + "and exists (select f from FolderJpaEntity f where f.id = :folderId and f.userId = :userId)")
    int moveToFolder(@Param("id") UUID id, @Param("userId") UUID userId, @Param("folderId") UUID folderId);

    /** Empties the folder field of this one file; the folder itself doesn't change. */
    @Modifying
    @Transactional
    @Query("update DocumentJpaEntity d set d.folderId = null where d.id = :documentId and d.userId = :userId")
    int removeFromFolder(@Param("documentId") UUID documentId, @Param("userId") UUID userId);
}
