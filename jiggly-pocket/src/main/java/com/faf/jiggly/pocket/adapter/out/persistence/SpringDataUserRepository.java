package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.Role;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data writes the implementation of this interface at startup.
 * {@code findByEmail} is a derived query: Spring Data turns the method name into
 * {@code select ... from users where email = ?} with the email as a bound parameter (no SQL injection).
 * Package-private: only {@link UserRepositoryAdapter} uses it; the rest of the app goes through the port.
 */
interface SpringDataUserRepository extends JpaRepository<UserJpaEntity, UUID> {

    Optional<UserJpaEntity> findByEmail(String email);

    boolean existsByRole(Role role);

    // long count();


    long countByLockedTrue();

    long countByTotpEnabledTrue();

    /** Spring Data passes the text as a bound parameter and escapes % and _, so they match only themselves. */
    Page<UserJpaEntity> findByEmailContaining(String text, Pageable pageable);

    /**
     * Replay protection in one atomic statement: stores the time step only if it is newer than the last accepted
     * one. Postgres locks the row for the UPDATE, so two requests with the same code can't both get 1 back.
     * Parameterized JPQL (:id, :step), never concatenated.
     */
    @Modifying
    @Transactional
    @Query("update UserJpaEntity u set u.totpLastStep = :step "
            + "where u.id = :id and (u.totpLastStep is null or u.totpLastStep < :step)")
    int acceptTimeStepIfNewer(@Param("id") UUID id, @Param("step") long step);

    /**
     * Changes only the lock, never the rest of the row (see UserJpaEntity.locked). The role is part of the condition,
     * so the database itself refuses to lock an account with another role. Returns the number of changed rows: 0 or 1.
     */
    @Modifying
    @Transactional
    @Query("update UserJpaEntity u set u.locked = :locked where u.id = :id and u.role = :role")
    int setLocked(@Param("id") UUID id, @Param("role") Role role, @Param("locked") boolean locked);

    @Modifying
    @Transactional
    @Query("update UserJpaEntity u set u.passwordHash = :newHash where u.id = :id and u.passwordHash = :oldHash")
    int changePasswordHash(@Param("id") UUID id, @Param("oldHash") String oldHash, @Param("newHash") String newHash);
}
