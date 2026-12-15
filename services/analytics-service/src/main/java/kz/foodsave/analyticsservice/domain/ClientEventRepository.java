package kz.foodsave.analyticsservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.UUID;

public interface ClientEventRepository extends JpaRepository<ClientEvent, UUID> {

    long countByOccurredAtGreaterThanEqual(Instant from);

    @Query("""
            SELECT COUNT(e) FROM ClientEvent e
            WHERE e.occurredAt >= :from AND e.platform IS NULL
            """)
    long countMissingPlatform(@Param("from") Instant from);

    @Query("""
            SELECT COUNT(e) FROM ClientEvent e
            WHERE e.occurredAt >= :from AND e.sessionId IS NULL
            """)
    long countMissingSession(@Param("from") Instant from);

    @Query("""
            SELECT COUNT(e) FROM ClientEvent e
            WHERE e.occurredAt >= :from AND e.schemaVersion IS NULL
            """)
    long countMissingSchemaVersion(@Param("from") Instant from);

    @Query("""
            SELECT COUNT(e) FROM ClientEvent e
            WHERE e.occurredAt >= :from AND e.userId IS NULL AND e.anonymousId IS NULL
            """)
    long countMissingIdentity(@Param("from") Instant from);

    @Query("""
            SELECT COUNT(e) FROM ClientEvent e
            WHERE e.occurredAt >= :from
              AND e.eventType IN ('CHECKOUT', 'BOOKING_CREATED', 'PURCHASE', 'ORDER_FULFILLED')
              AND e.checkoutId IS NULL
            """)
    long countConversionEventsMissingCheckoutId(@Param("from") Instant from);

    @Query("""
            SELECT COUNT(e) FROM ClientEvent e
            WHERE e.occurredAt >= :from AND e.eventType = 'ORDER_FULFILLED'
              AND e.platform = 'server'
            """)
    long countServerFulfilmentEvents(@Param("from") Instant from);
}
