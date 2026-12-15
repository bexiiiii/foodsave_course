package kz.foodsave.partnerservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PlatformCategoryRepository extends JpaRepository<PlatformCategory, UUID> {
    List<PlatformCategory> findByKindOrderBySortOrderAsc(String kind);
    List<PlatformCategory> findByKindAndActiveTrueOrderBySortOrderAsc(String kind);
}
