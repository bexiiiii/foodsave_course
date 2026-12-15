package kz.foodsave.posservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface PosCredentialsRepository extends JpaRepository<PosCredentials, UUID> {

    /** Кому пора синхронизироваться: активные, не отключённые, срок наступил (или не задан). */
    @org.springframework.data.jpa.repository.Query("""
            SELECT c FROM PosCredentials c
            WHERE c.active = true AND c.deletion.deletedAt IS NULL
              AND (c.nextSyncAt IS NULL OR c.nextSyncAt <= :now)
            ORDER BY c.nextSyncAt ASC NULLS FIRST
            """)
    java.util.List<PosCredentials> findDue(@org.springframework.data.repository.query.Param("now") java.time.Instant now,
                                           org.springframework.data.domain.Pageable page);
}
