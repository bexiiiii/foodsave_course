package kz.foodsave.paymentservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public final class FinanceRepos {

    private FinanceRepos() {}

    public interface ReconRunRepo extends JpaRepository<ReconciliationRun, UUID> {
        List<ReconciliationRun> findByProviderOrderByCreatedAtDesc(String provider);
    }

    public interface ReconEntryRepo extends JpaRepository<ReconEntry, UUID> {
        List<ReconEntry> findByRunIdOrderByStatusAsc(UUID runId);
        List<ReconEntry> findByRunIdAndStatus(UUID runId, String status);
    }

    public interface ManualAdjustmentRepo extends JpaRepository<ManualAdjustment, UUID> {
        List<ManualAdjustment> findByPartnerIdOrderByCreatedAtDesc(UUID partnerId);
    }
}
