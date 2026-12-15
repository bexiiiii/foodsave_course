package kz.foodsave.analyticsservice.application;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Пуши покупателям: что отправили, что открыли, что купили.
 *
 * <p>Отправки — analytics.push_deliveries (событие push.sent; held = true — контрольная
 * группа, которой пуш намеренно не отправили). Открытия —
 * события приложения PUSH_OPENED / NOTIFICATION_OPENED: id строки во входящих
 * приходит в notification_id, а у выпущенных сборок — в object_id. Заказ
 * относится к последнему пушу, отправленному этому покупателю за 24 часа до
 * заказа (last touch), поэтому один заказ не засчитывается двум кампаниям.</p>
 */
@Repository
public class PushCampaignRepository {

    /** Отменённые и неоплаченные заказы в конверсию не идут. */
    static final String NOT_AN_ORDER = "('CANCELLED','CANCELLED_LATE','PARTNER_CANCELLED','EXPIRED','PAYMENT_FAILED')";

    private final NamedParameterJdbcTemplate jdbc;

    public PushCampaignRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @param sent            дошло до FCM (основная группа)
     * @param opened          из них открыто нажатием
     * @param orders24h       заказы получивших за 24 часа после пуша
     * @param unsubscribed24h отписки (выключили пуши или их тип) за 24 часа после пуша
     * @param held            контрольная группа: пуш намеренно не отправлен
     * @param controlOrders24h заказы контрольной группы за 24 часа после «неотправленного» пуша
     */
    public record Row(String kind, String templateId, String broadcastId, String campaignId, String title,
                      long sent, long recipients, long opened, long orders24h, long unsubscribed24h,
                      long held, long controlOrders24h, Instant firstSentAt, Instant lastSentAt) {}

    /** Идемпотентно: повторная доставка события ту же отправку не удваивает. */
    public void saveDelivery(UUID notificationId, UUID userId, String templateId, String campaignId,
                             UUID broadcastId, String title, int devices, Instant sentAt, boolean held) {
        jdbc.update("""
                INSERT INTO analytics.push_deliveries
                    (notification_id, user_id, template_id, campaign_id, broadcast_id, title, devices, sent_at, held)
                VALUES (:notificationId, :userId, :templateId, :campaignId, :broadcastId, :title, :devices, :sentAt, :held)
                ON CONFLICT (notification_id) DO NOTHING
                """, new MapSqlParameterSource()
                .addValue("notificationId", notificationId)
                .addValue("userId", userId)
                .addValue("templateId", cut(templateId, 64))
                .addValue("campaignId", cut(campaignId, 96))
                .addValue("broadcastId", broadcastId)
                .addValue("title", cut(title, 255))
                .addValue("devices", Math.max(held ? 0 : 1, devices))
                .addValue("sentAt", Timestamp.from(sentAt))
                .addValue("held", held));
    }

    public void saveUnsubscribe(UUID userId, String types, Instant at) {
        jdbc.update("""
                INSERT INTO analytics.push_unsubscribes (user_id, types, unsubscribed_at)
                VALUES (:userId, :types, :at)
                """, new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("types", types == null || types.isBlank() ? "ALL" : cut(types, 64))
                .addValue("at", Timestamp.from(at)));
    }

    /**
     * Строка на шаблон и строка на каждую рассылку, свежие сверху. Заказ и отписка
     * относятся к последнему пушу (или «неотправленному» пушу контрольной группы) за
     * 24 часа до них, поэтому не засчитываются двум кампаниям сразу.
     */
    public List<Row> report(Instant from, Instant to) {
        return jdbc.query("""
                WITH d AS (
                    SELECT notification_id, user_id, template_id, campaign_id, broadcast_id, title, sent_at, held
                    FROM analytics.push_deliveries
                    WHERE sent_at >= :from AND sent_at < :to
                ), opens AS (
                    SELECT DISTINCT COALESCE(NULLIF(e.notification_id, ''), e.object_id::text) AS nid
                    FROM analytics.client_events e
                    WHERE e.event_type IN ('PUSH_OPENED', 'NOTIFICATION_OPENED')
                      AND e.occurred_at >= :from
                ), attributed AS (
                    SELECT DISTINCT ON (f.order_id) f.order_id, d.notification_id
                    FROM analytics.order_facts f
                    JOIN d ON d.user_id = f.customer_id
                          AND f.created_at >= d.sent_at
                          AND f.created_at < d.sent_at + INTERVAL '24 hours'
                    WHERE f.created_at >= :from AND f.status NOT IN %s
                    ORDER BY f.order_id, d.sent_at DESC
                ), bought AS (
                    SELECT notification_id, COUNT(*) AS orders FROM attributed GROUP BY notification_id
                ), unsub AS (
                    SELECT DISTINCT ON (u.id) u.id, d.notification_id
                    FROM analytics.push_unsubscribes u
                    JOIN d ON d.user_id = u.user_id AND NOT d.held
                          AND u.unsubscribed_at >= d.sent_at
                          AND u.unsubscribed_at < d.sent_at + INTERVAL '24 hours'
                    ORDER BY u.id, d.sent_at DESC
                ), left_after AS (
                    SELECT notification_id, COUNT(*) AS n FROM unsub GROUP BY notification_id
                )
                SELECT CASE WHEN d.broadcast_id IS NULL THEN 'TEMPLATE' ELSE 'BROADCAST' END AS kind,
                       d.template_id, d.broadcast_id::text AS broadcast_id,
                       MAX(d.campaign_id) AS campaign_id, MAX(d.title) AS title,
                       COUNT(*) FILTER (WHERE NOT d.held) AS sent,
                       COUNT(DISTINCT d.user_id) FILTER (WHERE NOT d.held) AS recipients,
                       COUNT(o.nid) FILTER (WHERE NOT d.held) AS opened,
                       COALESCE(SUM(b.orders) FILTER (WHERE NOT d.held), 0) AS orders,
                       COALESCE(SUM(l.n), 0) AS unsubscribed,
                       COUNT(*) FILTER (WHERE d.held) AS held,
                       COALESCE(SUM(b.orders) FILTER (WHERE d.held), 0) AS control_orders,
                       MIN(d.sent_at) AS first_sent, MAX(d.sent_at) AS last_sent
                FROM d
                LEFT JOIN opens o ON o.nid = d.notification_id::text
                LEFT JOIN bought b ON b.notification_id = d.notification_id
                LEFT JOIN left_after l ON l.notification_id = d.notification_id
                GROUP BY d.template_id, d.broadcast_id
                ORDER BY MAX(d.sent_at) DESC
                """.formatted(NOT_AN_ORDER),
                new MapSqlParameterSource()
                        .addValue("from", Timestamp.from(from))
                        .addValue("to", Timestamp.from(to)),
                (rs, n) -> new Row(rs.getString("kind"), rs.getString("template_id"), rs.getString("broadcast_id"),
                        rs.getString("campaign_id"), rs.getString("title"),
                        rs.getLong("sent"), rs.getLong("recipients"), rs.getLong("opened"), rs.getLong("orders"),
                        rs.getLong("unsubscribed"), rs.getLong("held"), rs.getLong("control_orders"),
                        rs.getTimestamp("first_sent").toInstant(), rs.getTimestamp("last_sent").toInstant()));
    }

    private static String cut(String s, int max) {
        if (s == null || s.isBlank()) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
