package kz.foodsave.orderservice.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Чтение заказов для аналитики админки: причины отмен и привычки покупателя.
 *
 * Отдельно от {@link OrderRepository}, чтобы отчёты не смешивались с
 * рабочими запросами заказа. Считаем в Java по компактным строкам: заказов
 * на платформе пока немного, а разрезов много (день, час, заведение, город…).
 */
public interface OrderInsightsRepository extends Repository<Order, UUID> {

    /**
     * Заказы, созданные в [from, to): [status, cancellationReasonCode, createdAt,
     * partnerId, boxId, customerId, totalAmount].
     */
    @Query("""
            SELECT o.status, o.cancellationReasonCode, o.createdAt,
                   o.partnerId, o.boxId, o.customerId, o.totalAmount
            FROM Order o
            WHERE o.createdAt >= :from AND o.createdAt < :to
            """)
    List<Object[]> facts(@Param("from") Instant from, @Param("to") Instant to, Pageable limit);

    String COMMENTS_WHERE = """
            WHERE o.status IN :statuses
              AND ((o.cancellationComment IS NOT NULL AND o.cancellationComment <> '')
                   OR (o.cancellationReasonCode IS NOT NULL AND o.cancellationReasonCode <> ''))
              AND o.createdAt >= :from AND o.createdAt < :to
              AND (:noQuery = true OR LOWER(COALESCE(o.cancellationComment, '')) LIKE :pattern)
            """;

    /**
     * Отмены, у которых причина названа: выбрана из списка и/или написана своими словами
     * («Другое» покупателя, отмена заведением или администратором), новые сверху. Раньше сюда
     * попадали только отмены с текстом, и выбранная причина без текста в списке не появлялась.
     */
    @Query(value = "SELECT o FROM Order o " + COMMENTS_WHERE + " ORDER BY o.createdAt DESC",
            countQuery = "SELECT COUNT(o) FROM Order o " + COMMENTS_WHERE)
    Page<Order> cancellationComments(@Param("statuses") Collection<OrderStatus> statuses,
                                     @Param("from") Instant from,
                                     @Param("to") Instant to,
                                     @Param("noQuery") boolean noQuery,
                                     @Param("pattern") String pattern,
                                     Pageable pageable);

    /** Все заказы покупателя: [status, createdAt, partnerId, quantity, totalAmount, cancellationReasonCode]. */
    @Query("""
            SELECT o.status, o.createdAt, o.partnerId, o.quantity, o.totalAmount, o.cancellationReasonCode
            FROM Order o
            WHERE o.customerId = :customerId
            ORDER BY o.createdAt
            """)
    List<Object[]> customerFacts(@Param("customerId") UUID customerId);

    /**
     * Покупатели платформы одной строкой: [customerId, orders, completed, spent (выданные),
     * firstCompletedAt, lastCompletedAt, noShows, customerCancels, lastOrderAt].
     */
    @Query("""
            SELECT o.customerId, COUNT(o),
                   SUM(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.COMPLETED THEN 1 ELSE 0 END),
                   SUM(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.COMPLETED THEN o.totalAmount ELSE 0 END),
                   MIN(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.COMPLETED THEN o.createdAt END),
                   MAX(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.COMPLETED THEN o.createdAt END),
                   SUM(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.NO_SHOW THEN 1 ELSE 0 END),
                   SUM(CASE WHEN o.status IN (kz.foodsave.orderservice.domain.OrderStatus.CANCELLED,
                                              kz.foodsave.orderservice.domain.OrderStatus.CANCELLED_EARLY,
                                              kz.foodsave.orderservice.domain.OrderStatus.CANCELLED_LATE) THEN 1 ELSE 0 END),
                   MAX(o.createdAt)
            FROM Order o
            GROUP BY o.customerId
            """)
    List<Object[]> customerAggregates();

    /**
     * Постоянные покупатели заведений по выданным заказам: [partnerId, customerId, completed,
     * firstAt, lastAt, spent]. С partnerId — только это заведение.
     */
    @Query("""
            SELECT o.partnerId, o.customerId, COUNT(o), MIN(o.createdAt), MAX(o.createdAt), SUM(o.totalAmount)
            FROM Order o
            WHERE o.status = kz.foodsave.orderservice.domain.OrderStatus.COMPLETED
              AND (:anyPartner = true OR o.partnerId = :partnerId)
            GROUP BY o.partnerId, o.customerId
            HAVING COUNT(o) >= :minOrders
            ORDER BY COUNT(o) DESC, MAX(o.createdAt) DESC
            """)
    List<Object[]> regulars(@Param("anyPartner") boolean anyPartner,
                            @Param("partnerId") UUID partnerId,
                            @Param("minOrders") long minOrders,
                            Pageable limit);
}
