package kz.foodsave.orderservice.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    Page<Order> findByCustomerId(UUID customerId, Pageable pageable);

    Page<Order> findByCustomerIdAndStatusIn(UUID customerId, java.util.Collection<OrderStatus> statuses, Pageable pageable);

    Page<Order> findByPartnerId(UUID partnerId, Pageable pageable);

    /** Заказы, зависшие в ожидании оплаты — для sweeper'а. */
    List<Order> findByStatusAndCreatedAtBefore(OrderStatus status, Instant createdBefore);

    /** Оплаченные и собранные заказы, чьё окно выдачи уже закрылось — для NO_SHOW sweeper'а. */
    List<Order> findByStatusInAndPickupWindowEndBefore(java.util.Collection<OrderStatus> statuses, Instant end);

    /** Active orders whose pickup starts inside a narrow reminder window. */
    List<Order> findByStatusInAndPickupWindowStartBetween(java.util.Collection<OrderStatus> statuses,
                                                           Instant from, Instant to);

    /** Active orders whose pickup closes inside a narrow reminder window. */
    List<Order> findByStatusInAndPickupWindowEndBetween(java.util.Collection<OrderStatus> statuses,
                                                         Instant from, Instant to);

    /**
     * Фильтр общего списка заказов в админке.
     *
     * Пустые коллекции в IN сюда не передаём — вместо них флаги anyStatus/noQuery
     * и список-заглушка из одного нулевого UUID (см. OrderService.adminOrderRows).
     * Поиск q: префикс id (он же номер заказа — первые 8 символов id) либо
     * заведения/боксы, чьё название совпало с запросом; названия живут в
     * соседних сервисах, поэтому их id подбирает AdminOrderLabels.
     * ORDER BY нет намеренно: сортировка приходит из Pageable.
     */
    String ADMIN_SEARCH_WHERE = """
            WHERE (:anyStatus = true OR o.status IN :statuses)
              AND (:partnerId IS NULL OR o.partnerId = :partnerId)
              AND (:customerId IS NULL OR o.customerId = :customerId)
              AND (CAST(:from AS timestamp) IS NULL OR o.createdAt >= :from)
              AND (CAST(:to AS timestamp) IS NULL OR o.createdAt < :to)
              AND (:noQuery = true
                   OR CAST(o.id AS String) LIKE :idPrefix
                   OR o.partnerId IN :qPartnerIds
                   OR o.boxId IN :qBoxIds)
            """;

    @Query(value = "SELECT o FROM Order o " + ADMIN_SEARCH_WHERE,
            countQuery = "SELECT COUNT(o) FROM Order o " + ADMIN_SEARCH_WHERE)
    Page<Order> adminSearch(@Param("anyStatus") boolean anyStatus,
                            @Param("statuses") java.util.Collection<OrderStatus> statuses,
                            @Param("partnerId") UUID partnerId,
                            @Param("customerId") UUID customerId,
                            @Param("from") Instant from,
                            @Param("to") Instant to,
                            @Param("noQuery") boolean noQuery,
                            @Param("idPrefix") String idPrefix,
                            @Param("qPartnerIds") java.util.Collection<UUID> qPartnerIds,
                            @Param("qBoxIds") java.util.Collection<UUID> qBoxIds,
                            Pageable pageable);

    /**
     * Неявки по заведениям за период: [partnerId, orders, noShows, lateCancels, lastNoShowAt].
     * Неоплаченные (PENDING / EXPIRED) не считаем — до выдачи они не доходили.
     * Сортировку по доле делаем в Java: доля — дробь, в JPQL её считать неудобно.
     */
    @Query("""
            SELECT o.partnerId,
                   COUNT(o),
                   SUM(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.NO_SHOW
                            THEN 1 ELSE 0 END),
                   SUM(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.CANCELLED_LATE
                            THEN 1 ELSE 0 END),
                   MAX(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.NO_SHOW
                            THEN o.cancelledAt END)
            FROM Order o
            WHERE o.createdAt >= :since
              AND o.status NOT IN (kz.foodsave.orderservice.domain.OrderStatus.PENDING,
                                   kz.foodsave.orderservice.domain.OrderStatus.EXPIRED)
            GROUP BY o.partnerId
            HAVING COUNT(o) >= :minOrders
            """)
    List<Object[]> noShowStats(@Param("since") Instant since, @Param("minOrders") long minOrders);

    /**
     * Журнал изменений заказа из orders.audit_log, новые сверху.
     * Нативно, потому что общая сущность AuditLog не отдаёт before/after наружу.
     * [id, actor_user_id, actor_role, action, before_data, after_data, success, created_at]
     */
    @Query(value = """
            SELECT a.id, a.actor_user_id, a.actor_role, a.action,
                   CAST(a.before_data AS text), CAST(a.after_data AS text),
                   a.success, a.created_at
            FROM orders.audit_log a
            WHERE a.resource_id = :orderId
            ORDER BY a.created_at DESC
            LIMIT 200
            """, nativeQuery = true)
    List<Object[]> auditOf(@Param("orderId") UUID orderId);

    /** Все заведения, у которых были заказы, — для поиска заказов по названию заведения. */
    @Query("SELECT DISTINCT o.partnerId FROM Order o")
    List<UUID> distinctPartnerIds();

    /** Все боксы, которые заказывали, — для поиска заказов по названию бокса. */
    @Query("SELECT DISTINCT o.boxId FROM Order o")
    List<UUID> distinctBoxIds();

    /**
     * Портрет покупателя одной строкой на человека: сколько заказал, сколько
     * боксов забрал, сколько потратил, когда покупал впервые и в последний раз.
     *
     * Список покупателей в админке показывает это прямо в строке, поэтому
     * считаем пачкой на всю страницу — по запросу на каждого было бы 50 запросов.
     * Деньги считаем только по выданным заказам: отменённый заказ денег не принёс.
     */
    @Query("""
            SELECT o.customerId,
                   COUNT(o),
                   SUM(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.COMPLETED
                            THEN 1 ELSE 0 END),
                   SUM(CASE WHEN o.status IN (kz.foodsave.orderservice.domain.OrderStatus.CANCELLED,
                                              kz.foodsave.orderservice.domain.OrderStatus.CANCELLED_EARLY,
                                              kz.foodsave.orderservice.domain.OrderStatus.CANCELLED_LATE,
                                              kz.foodsave.orderservice.domain.OrderStatus.EXPIRED,
                                              kz.foodsave.orderservice.domain.OrderStatus.NO_SHOW,
                                              kz.foodsave.orderservice.domain.OrderStatus.PARTNER_CANCELLED)
                            THEN 1 ELSE 0 END),
                   SUM(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.COMPLETED
                            THEN o.quantity ELSE 0 END),
                   SUM(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.COMPLETED
                            THEN o.totalAmount ELSE 0 END),
                   MIN(o.createdAt),
                   MAX(o.createdAt),
                   COUNT(DISTINCT o.partnerId)
            FROM Order o
            WHERE o.customerId IN :customerIds
            GROUP BY o.customerId
            """)
    List<Object[]> customerStats(@Param("customerIds") java.util.Collection<UUID> customerIds);

    /** Где покупатель берёт боксы: заведения по числу заказов, самое частое первым. */
    @Query("""
            SELECT o.partnerId, COUNT(o),
                   SUM(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.COMPLETED
                            THEN o.totalAmount ELSE 0 END),
                   MAX(o.createdAt)
            FROM Order o
            WHERE o.customerId = :customerId
            GROUP BY o.partnerId
            ORDER BY COUNT(o) DESC
            """)
    List<Object[]> customerPartners(@Param("customerId") UUID customerId);

    /** Какие боксы покупатель берёт: по числу покупок, самый частый первым. */
    @Query("""
            SELECT o.boxId, COUNT(o), SUM(o.quantity),
                   SUM(CASE WHEN o.status = kz.foodsave.orderservice.domain.OrderStatus.COMPLETED
                            THEN o.totalAmount ELSE 0 END),
                   MAX(o.createdAt)
            FROM Order o
            WHERE o.customerId = :customerId
            GROUP BY o.boxId
            ORDER BY COUNT(o) DESC
            """)
    List<Object[]> customerBoxes(@Param("customerId") UUID customerId);

    @Query("""
            SELECT o FROM Order o
            WHERE o.partnerId = :partnerId
              AND o.status IN (kz.foodsave.orderservice.domain.OrderStatus.CONFIRMED,
                               kz.foodsave.orderservice.domain.OrderStatus.READY)
              AND o.orderCodeHash = :hash
            """)
    Optional<Order> findActiveByPartnerAndCodeHash(@Param("partnerId") UUID partnerId,
                                                   @Param("hash") String hash);

    @Query("""
            SELECT o FROM Order o
            WHERE o.partnerId = :partnerId
              AND (:from IS NULL OR o.createdAt >= :from)
              AND (:to   IS NULL OR o.createdAt <= :to)
            """)
    List<Order> findByPartnerInRange(@Param("partnerId") UUID partnerId,
                                     @Param("from") Instant from,
                                     @Param("to") Instant to);
}
