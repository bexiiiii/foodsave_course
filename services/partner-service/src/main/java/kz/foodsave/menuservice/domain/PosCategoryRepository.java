package kz.foodsave.menuservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PosCategoryRepository extends JpaRepository<PosCategoryEntity, UUID> {
    Optional<PosCategoryEntity> findByPartnerIdAndExternalId(UUID partnerId, String externalId);
    List<PosCategoryEntity> findByPartnerIdAndHiddenFalseOrderBySortOrderAscNameAsc(UUID partnerId);
}
