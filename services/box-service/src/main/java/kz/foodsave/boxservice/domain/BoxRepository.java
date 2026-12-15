package kz.foodsave.boxservice.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BoxRepository extends JpaRepository<Box, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Box b WHERE b.id = :id")
    Optional<Box> findByIdForUpdate(@Param("id") UUID id);

    List<Box> findByPartnerIdAndStatusNot(UUID partnerId, BoxStatus excluded);

    List<Box> findByPartnerId(UUID partnerId);

    /**
     * Backoffice inventory must include hidden, sold out and archived boxes.
     * Customer-facing search deliberately excludes them, so it cannot power
     * the platform catalogue.
     */
    Page<Box> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<Box> findByTitleContainingIgnoreCaseOrPartnerNameDenormContainingIgnoreCaseOrderByCreatedAtDesc(
            String title, String partnerName, Pageable pageable);

    /** geo_point не маппится в сущность (тип PostGIS) — пишем его отдельным запросом. */
    @Modifying
    @Query(value = "UPDATE boxes.boxes SET geo_point = ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography "
            + "WHERE id = :id", nativeQuery = true)
    int setGeoPoint(@Param("id") UUID id, @Param("lat") double lat, @Param("lng") double lng);

    /**
     * Сколько боксов у каждого заведения можно купить прямо сейчас.
     * Те же условия, что у ленты: не скрыт, AVAILABLE, окно выдачи не прошло.
     */
    @Query(value = "SELECT CAST(b.partner_id AS text) AS partner_id, COUNT(*) AS boxes, "
            + "COALESCE(SUM(b.quantity_available), 0) AS quantity, MIN(b.price) AS min_price, "
            + "(ARRAY_AGG(b.image_url ORDER BY b.created_at DESC) FILTER (WHERE b.image_url IS NOT NULL))[1] AS cover "
            + "FROM boxes.boxes b "
            + "WHERE b.partner_id IN (:partnerIds) AND b.hidden = FALSE AND b.status = 'AVAILABLE' "
            + "AND b.quantity_available > 0 AND b.pickup_window_end > now() "
            + "GROUP BY b.partner_id", nativeQuery = true)
    List<Object[]> countAvailableByPartners(@Param("partnerIds") List<UUID> partnerIds);
}
