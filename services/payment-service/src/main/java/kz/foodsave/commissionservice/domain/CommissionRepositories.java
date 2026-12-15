package kz.foodsave.commissionservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public final class CommissionRepositories {
    private CommissionRepositories() {}

    public interface GlobalRepo extends JpaRepository<GlobalCommission, Short> {}
    public interface OverrideRepo extends JpaRepository<PartnerOverride, UUID> {}
    public interface CategoryRepo extends JpaRepository<CategoryOverride, UUID> {}
    public interface HistoryRepo extends JpaRepository<CommissionHistory, UUID>,
            org.springframework.data.jpa.repository.JpaSpecificationExecutor<CommissionHistory> {}
}
