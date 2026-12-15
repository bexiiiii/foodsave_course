package kz.foodsave.posservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface SyncRunRepository extends JpaRepository<SyncRun, UUID> {

    Optional<SyncRun> findFirstByPartnerIdOrderByStartedAtDesc(UUID partnerId);

    /** История для админки: последние 20 запусков. */
    java.util.List<SyncRun> findTop20ByPartnerIdOrderByStartedAtDesc(UUID partnerId);
}
