package com.faf.jiggly.pocket.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Spring Data writes the implementation at startup. {@code findById} and {@code saveAndFlush} come from
 * {@link JpaRepository}; all queries use bound parameters (no SQL is built from strings).
 * Package-private: only {@link DocumentRepositoryAdapter} uses it; the rest of the app goes through the port.
 */
interface SpringDataDocumentRepository extends JpaRepository<DocumentJpaEntity, UUID> {
}
