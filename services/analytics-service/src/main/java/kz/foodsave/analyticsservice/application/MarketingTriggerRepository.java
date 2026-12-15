package kz.foodsave.analyticsservice.application;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Поводы для маркетинговых пушей, которые видны только по данным аналитики:
 * события приложения (корзина) и история заказов.
 */
@Repository
public class MarketingTriggerRepository {

    /** Отменённые и неоплаченные заказы заказом не считаются. */
    static final String NOT_AN_ORDER = PushCampaignRepository.NOT_AN_ORDER;

    private final NamedParameterJdbcTemplate jdbc;

    public MarketingTriggerRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Cart(UUID customerId, UUID boxId) {}

    public record PastOrder(UUID orderId, UUID customerId, UUID boxId, UUID partnerId) {}

    /**
     * Положил бокс в корзину в окне [from, to) и с тех пор не оформил заказ: нет ни заказа,
     * ни события оформления в приложении. На человека — последний бокс из корзины.
     */
    public List<Cart> abandonedCarts(Instant from, Instant to) {
        return jdbc.query("""
                SELECT DISTINCT ON (c.user_id) c.user_id, c.object_id
                FROM analytics.client_events c
                WHERE c.event_type = 'ADD_TO_CART'
                  AND c.occurred_at >= :from AND c.occurred_at < :to
                  AND c.user_id IS NOT NULL AND c.object_id IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM analytics.order_facts f
                                  WHERE f.customer_id = c.user_id AND f.created_at >= c.occurred_at)
                  AND NOT EXISTS (SELECT 1 FROM analytics.client_events e
                                  WHERE e.user_id = c.user_id AND e.occurred_at >= c.occurred_at
                                    AND e.event_type IN ('BOOKING_CREATED', 'CHECKOUT_CONFIRMED', 'PURCHASE'))
                ORDER BY c.user_id, c.occurred_at DESC
                """, window(from, to),
                (rs, n) -> new Cart((UUID) rs.getObject(1), (UUID) rs.getObject(2)));
    }

    /** Заказы, выданные в окне [from, to). */
    public List<PastOrder> completedBetween(Instant from, Instant to) {
        return jdbc.query("""
                SELECT f.order_id, f.customer_id, f.box_id, f.partner_id
                FROM analytics.order_facts f
                WHERE f.status = 'COMPLETED' AND f.completed_at >= :from AND f.completed_at < :to
                """, window(from, to), MarketingTriggerRepository::pastOrder);
    }

    /**
     * Заказы, выданные в окне [from, to), после которых человек больше ничего не заказывал —
     * кандидаты на «повторить». На человека — последний такой заказ.
     */
    public List<PastOrder> completedWithoutRepeat(Instant from, Instant to) {
        return jdbc.query("""
                SELECT DISTINCT ON (f.customer_id) f.order_id, f.customer_id, f.box_id, f.partner_id
                FROM analytics.order_facts f
                WHERE f.status = 'COMPLETED' AND f.completed_at >= :from AND f.completed_at < :to
                  AND NOT EXISTS (SELECT 1 FROM analytics.order_facts n
                                  WHERE n.customer_id = f.customer_id AND n.created_at > f.created_at
                                    AND n.status NOT IN %s)
                ORDER BY f.customer_id, f.completed_at DESC
                """.formatted(NOT_AN_ORDER), window(from, to), MarketingTriggerRepository::pastOrder);
    }

    /**
     * Покупатели, чей привычный час заказа (по Алматы) — {@code hour}: за последние
     * {@code days} дней не меньше {@code minOrders} заказов, и больше всего — в этот час
     * (не меньше двух).
     */
    public List<UUID> customersWithHabitHour(int hour, Instant since, int minOrders) {
        return jdbc.query("""
                WITH o AS (
                    SELECT customer_id,
                           EXTRACT(HOUR FROM created_at AT TIME ZONE 'Asia/Almaty')::int AS h
                    FROM analytics.order_facts
                    WHERE created_at >= :since AND status NOT IN %s
                ), per_hour AS (
                    SELECT customer_id, h, COUNT(*) AS n,
                           SUM(COUNT(*)) OVER (PARTITION BY customer_id) AS total,
                           ROW_NUMBER() OVER (PARTITION BY customer_id ORDER BY COUNT(*) DESC, h) AS rn
                    FROM o GROUP BY customer_id, h
                )
                SELECT customer_id FROM per_hour
                WHERE rn = 1 AND h = :hour AND n >= 2 AND total >= :minOrders
                """.formatted(NOT_AN_ORDER),
                new MapSqlParameterSource().addValue("hour", hour)
                        .addValue("since", Timestamp.from(since)).addValue("minOrders", minOrders),
                (rs, n) -> (UUID) rs.getObject(1));
    }

    private static MapSqlParameterSource window(Instant from, Instant to) {
        return new MapSqlParameterSource().addValue("from", Timestamp.from(from)).addValue("to", Timestamp.from(to));
    }

    private static PastOrder pastOrder(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new PastOrder((UUID) rs.getObject(1), (UUID) rs.getObject(2), (UUID) rs.getObject(3),
                (UUID) rs.getObject(4));
    }
}
