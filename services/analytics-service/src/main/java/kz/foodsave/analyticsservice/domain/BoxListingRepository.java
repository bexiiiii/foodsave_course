package kz.foodsave.analyticsservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface BoxListingRepository extends JpaRepository<BoxListing, UUID> {

    /** Heatmap "когда партнёры выкладывают боксы" — counts (dow, hour). */
    @Query("""
            SELECT new kz.foodsave.analyticsservice.domain.HourBucket(
                l.createdDow, l.createdHour, COUNT(l)
            )
            FROM BoxListing l
            WHERE (:partnerId IS NULL OR l.partnerId = :partnerId)
              AND l.createdAt >= :from AND l.createdAt < :to
            GROUP BY l.createdDow, l.createdHour
            ORDER BY l.createdDow, l.createdHour
            """)
    List<HourBucket> listingHeatmap(@Param("partnerId") UUID partnerId,
                                    @Param("from") Instant from, @Param("to") Instant to);
}
