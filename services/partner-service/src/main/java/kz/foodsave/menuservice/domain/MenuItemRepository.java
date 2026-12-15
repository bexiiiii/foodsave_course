package kz.foodsave.menuservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MenuItemRepository extends JpaRepository<MenuItem, UUID> {

    List<MenuItem> findByPartnerIdAndArchivedFalse(UUID partnerId);

    List<MenuItem> findByArchivedFalseOrderByPartnerIdAscNameAsc();

    /** Вместе с удалёнными — для админки. */
    List<MenuItem> findByPartnerId(UUID partnerId);

    Optional<MenuItem> findByPartnerIdAndExternalId(UUID partnerId, String externalId);

    @Query("""
            SELECT m FROM MenuItem m
            WHERE m.partnerId = :partnerId
              AND m.archived = false
              AND m.stockQuantity <= :threshold
            ORDER BY m.stockQuantity ASC
            """)
    List<MenuItem> findLowStock(@Param("partnerId") UUID partnerId, @Param("threshold") int threshold);
}
