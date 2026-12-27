package com.faf.jiggly.pocket.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/** Only {@link FolderRepositoryAdapter} uses it. All queries use bound parameters. */
interface SpringDataFolderRepository extends JpaRepository<FolderJpaEntity, UUID> {

    /** The owner is part of the condition: a user can only ever get their own folders. */
    @Query("select f from FolderJpaEntity f where f.userId = :userId order by lower(f.name)")
    List<FolderJpaEntity> findByOwner(@Param("userId") UUID userId);

    long countByUserId(UUID userId);
}
