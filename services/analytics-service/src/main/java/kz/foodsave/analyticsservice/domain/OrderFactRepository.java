package kz.foodsave.analyticsservice.domain;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OrderFactRepository extends JpaRepository<OrderFact, UUID> {

    @Query("""
            SELECT COUNT(o) FROM OrderFact o
            WHERE o.createdAt >= :from AND o.status = 'COMPLETED'
            """)
    long fulfilledEvidenceCount(@Param("from") Instant from);

    @Query("""
            SELECT COUNT(o) FROM OrderFact o
            WHERE o.createdAt >= :from AND o.status = 'COMPLETED' AND o.completedAt IS NOT NULL
            """)
    long strictCompletedCount(@Param("from") Instant from);

    @Query("""
            SELECT COUNT(o) FROM OrderFact o
            WHERE o.status = 'COMPLETED' AND o.completedAt >= :from
            """)
    long completedSince(@Param("from") Instant from);

    @Query("""
            SELECT new kz.foodsave.analyticsservice.domain.PartnerStats(
                COUNT(o),
                COALESCE(SUM(o.totalAmount), 0),
                COALESCE(SUM(o.foodWeightGrams), 0),
                COALESCE(AVG(o.totalAmount), 0)
            )
            FROM OrderFact o
            WHERE o.partnerId = :partnerId
              AND o.createdAt >= :from AND o.createdAt < :to
              AND o.status IN ('CONFIRMED','READY','COMPLETED')
            """)
    PartnerStats partnerStatsBetween(@Param("partnerId") UUID partnerId,
                                     @Param("from") Instant from, @Param("to") Instant to);

    /**
     * Заказы и выручка по дням для графика в приложении партнёра.
     * Дни без заказов сюда не попадают: пустые точки добавляет клиент,
     * иначе запрос пришлось бы джойнить с generate_series ради нулей.
     */
    @Query(value = """
            SELECT date_trunc('day', o.created_at AT TIME ZONE :tz)::date AS day,
                   COUNT(*)                                               AS orders,
                   COALESCE(SUM(o.total_amount), 0)                       AS gmv
            FROM analytics.order_facts o
            WHERE o.partner_id = :partnerId
              AND o.created_at >= :from AND o.created_at < :to
              AND o.status IN ('CONFIRMED','READY','COMPLETED')
            GROUP BY day
            ORDER BY day
            """, nativeQuery = true)
    List<DailyRow> partnerDailyBetween(@Param("partnerId") UUID partnerId,
                                       @Param("from") Instant from,
                                       @Param("to") Instant to,
                                       @Param("tz") String timeZone);

    /** То же по всей платформе — график «Заказы по дням» на главной админки. */
    @Query(value = """
            SELECT date_trunc('day', o.created_at AT TIME ZONE :tz)::date AS day,
                   COUNT(*)                                               AS orders,
                   COALESCE(SUM(o.total_amount), 0)                       AS gmv
            FROM analytics.order_facts o
            WHERE o.created_at >= :from AND o.created_at < :to
              AND o.status IN ('CONFIRMED','READY','COMPLETED')
            GROUP BY day
            ORDER BY day
            """, nativeQuery = true)
    List<DailyRow> platformDailyBetween(@Param("from") Instant from,
                                        @Param("to") Instant to,
                                        @Param("tz") String timeZone);

    /** Проекция под нативный запрос: Spring сам свяжет колонки по именам. */
    interface DailyRow {
        java.time.LocalDate getDay();
        long getOrders();
        java.math.BigDecimal getGmv();
    }

    @Query("""
            SELECT new kz.foodsave.analyticsservice.domain.PlatformStats(
                COUNT(DISTINCT o.customerId),
                COUNT(DISTINCT o.partnerId),
                COUNT(o),
                COALESCE(SUM(o.totalAmount), 0),
                COALESCE(SUM(o.foodWeightGrams), 0)
            )
            FROM OrderFact o
            WHERE o.createdAt >= :from AND o.createdAt < :to
              AND o.status IN ('CONFIRMED','READY','COMPLETED')
            """)
    PlatformStats platformStatsBetween(@Param("from") Instant from, @Param("to") Instant to);

    /** Топ-боксы по количеству заказов за период (опционально по партнёру). */
    @Query("""
            SELECT new kz.foodsave.analyticsservice.domain.TopBox(
                o.boxId, o.partnerId, COUNT(o), COALESCE(SUM(o.totalAmount), 0)
            )
            FROM OrderFact o
            WHERE o.createdAt >= :from AND o.createdAt < :to
              AND o.status IN ('CONFIRMED','READY','COMPLETED')
              AND (:partnerId IS NULL OR o.partnerId = :partnerId)
            GROUP BY o.boxId, o.partnerId
            ORDER BY COUNT(o) DESC, COALESCE(SUM(o.totalAmount), 0) DESC
            """)
    List<TopBox> topBoxes(@Param("partnerId") UUID partnerId,
                          @Param("from") Instant from,
                          @Param("to") Instant to,
                          Pageable pageable);

    /** Сырьё Quality Score одного партнёра за период. */
    @Query("""
            SELECT new kz.foodsave.analyticsservice.domain.QualityCounts(
                :partnerId,
                COUNT(o),
                SUM(CASE WHEN o.status = 'COMPLETED' THEN 1L ELSE 0L END),
                SUM(CASE WHEN o.status IN ('CANCELLED','CANCELLED_EARLY','CANCELLED_LATE','NO_SHOW','PARTNER_CANCELLED','EXPIRED') THEN 1L ELSE 0L END)
            )
            FROM OrderFact o
            WHERE o.partnerId = :partnerId AND o.createdAt >= :from
            """)
    QualityCounts qualityCounts(@Param("partnerId") UUID partnerId, @Param("from") Instant from);

    /** Cancellation SLA сырьё строго в окне [from, to), чтобы сравнивать недели без пересечения. */
    @Query("""
            SELECT new kz.foodsave.analyticsservice.domain.QualityCounts(
                :partnerId,
                COUNT(o),
                SUM(CASE WHEN o.status = 'COMPLETED' THEN 1L ELSE 0L END),
                SUM(CASE WHEN o.status IN ('CANCELLED','CANCELLED_EARLY','CANCELLED_LATE','NO_SHOW','PARTNER_CANCELLED','EXPIRED') THEN 1L ELSE 0L END)
            )
            FROM OrderFact o
            WHERE o.partnerId = :partnerId AND o.createdAt >= :from AND o.createdAt < :to
            """)
    QualityCounts qualityCountsBetween(@Param("partnerId") UUID partnerId,
                                       @Param("from") Instant from,
                                       @Param("to") Instant to);

    /** Сырьё Quality Score по всем партнёрам за период. */
    @Query("""
            SELECT new kz.foodsave.analyticsservice.domain.QualityCounts(
                o.partnerId,
                COUNT(o),
                SUM(CASE WHEN o.status = 'COMPLETED' THEN 1L ELSE 0L END),
                SUM(CASE WHEN o.status IN ('CANCELLED','CANCELLED_EARLY','CANCELLED_LATE','NO_SHOW','PARTNER_CANCELLED','EXPIRED') THEN 1L ELSE 0L END)
            )
            FROM OrderFact o
            WHERE o.createdAt >= :from
            GROUP BY o.partnerId
            """)
    List<QualityCounts> qualityCountsAll(@Param("from") Instant from);

    /** То же в окне [from, to) — Quality Score за выбранные даты. */
    @Query("""
            SELECT new kz.foodsave.analyticsservice.domain.QualityCounts(
                o.partnerId,
                COUNT(o),
                SUM(CASE WHEN o.status = 'COMPLETED' THEN 1L ELSE 0L END),
                SUM(CASE WHEN o.status IN ('CANCELLED','CANCELLED_EARLY','CANCELLED_LATE','NO_SHOW','PARTNER_CANCELLED','EXPIRED') THEN 1L ELSE 0L END)
            )
            FROM OrderFact o
            WHERE o.createdAt >= :from AND o.createdAt < :to
            GROUP BY o.partnerId
            """)
    List<QualityCounts> qualityCountsAllBetween(@Param("from") Instant from, @Param("to") Instant to);

    /** Partners that have enough history to evaluate the two SLA windows. */
    @Query("""
            SELECT DISTINCT o.partnerId FROM OrderFact o
            WHERE o.createdAt >= :from
            """)
    List<UUID> partnerIdsWithOrdersSince(@Param("from") Instant from);

    /** Активных заказов партнёра в окне [from, to) — для Partner Activity Score. */
    @Query("""
            SELECT COUNT(o) FROM OrderFact o
            WHERE o.partnerId = :partnerId AND o.createdAt >= :from AND o.createdAt < :to
              AND o.status IN ('CONFIRMED','READY','COMPLETED')
            """)
    long activeOrderCountBetween(@Param("partnerId") UUID partnerId,
                                 @Param("from") Instant from, @Param("to") Instant to);

    /** То же самое сразу по всем партнёрам — для ranking без N+1. */
    @Query("""
            SELECT o.partnerId, COUNT(o) FROM OrderFact o
            WHERE o.createdAt >= :from AND o.createdAt < :to
              AND o.status IN ('CONFIRMED','READY','COMPLETED')
            GROUP BY o.partnerId
            """)
    List<Object[]> activeOrderCountsAllBetween(@Param("from") Instant from, @Param("to") Instant to);

    /** Heatmap покупок: 7 (dow) × 24 (hour) → count. */
    @Query("""
            SELECT new kz.foodsave.analyticsservice.domain.HourBucket(
                o.createdDow, o.createdHour, COUNT(o)
            )
            FROM OrderFact o
            WHERE o.createdAt >= :from AND o.createdAt < :to
              AND o.status IN ('CONFIRMED','READY','COMPLETED')
              AND (:partnerId IS NULL OR o.partnerId = :partnerId)
            GROUP BY o.createdDow, o.createdHour
            ORDER BY o.createdDow, o.createdHour
            """)
    List<HourBucket> orderHeatmap(@Param("partnerId") UUID partnerId,
                                  @Param("from") Instant from, @Param("to") Instant to);

    /** Топ часов покупок (peak hours) — упорядочены по count DESC. */
    @Query("""
            SELECT new kz.foodsave.analyticsservice.domain.HourCount(
                o.createdHour, COUNT(o)
            )
            FROM OrderFact o
            WHERE o.createdAt >= :from AND o.createdAt < :to
              AND o.status IN ('CONFIRMED','READY','COMPLETED')
              AND (:partnerId IS NULL OR o.partnerId = :partnerId)
            GROUP BY o.createdHour
            ORDER BY COUNT(o) DESC
            """)
    List<HourCount> peakHours(@Param("partnerId") UUID partnerId,
                              @Param("from") Instant from, @Param("to") Instant to);
}
