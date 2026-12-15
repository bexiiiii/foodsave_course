package kz.foodsave.orderservice.legacy;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;

/**
 * Таблица {@code orders.legacy_synced_orders}: заказ нового бэкенда ↔ заказ старого.
 *
 * <p>JdbcTemplate поверх основного DataSource участвует в текущей JPA-транзакции,
 * поэтому связь коммитится/откатывается вместе с самим заказом.</p>
 *
 * <p>{@code managed=false} — строки, созданные старым python-скриптом синхронизации
 * до 2026-10; их статусы мост не трогает.</p>
 */
@Component
public class LegacyOrderLinks {

    private final JdbcTemplate jdbc;

    public LegacyOrderLinks(DataSource dataSource) {
        this.jdbc = new JdbcTemplate(dataSource);
    }

    public record Link(UUID orderId, long legacyOrderId, String newStatus, String pushedStatus,
                       String legacyStatus, boolean pickupCodePushed, String orderCode,
                       String paymentMethod) {}

    public void insert(UUID orderId, long legacyOrderId) {
        jdbc.update("""
                INSERT INTO orders.legacy_synced_orders
                       (order_id, legacy_order_id, synced_at, managed, pushed_status, legacy_status, updated_at)
                VALUES (?, ?, now(), true, 'PENDING', 'CREATED', now())
                ON CONFLICT (order_id) DO NOTHING
                """, orderId, legacyOrderId);
    }

    /**
     * Связь для заказа, пришедшего из мини-аппа. pushed_status пуст: первый же проход
     * сверки подтвердит заказ в старой БД и запишет туда код выдачи.
     *
     * @return false, если этот заказ старой БД уже привязан (импорт повторять нельзя)
     */
    public boolean insertImported(UUID orderId, long legacyOrderId, String legacyStatus) {
        return jdbc.update("""
                INSERT INTO orders.legacy_synced_orders
                       (order_id, legacy_order_id, synced_at, managed, pushed_status, legacy_status, updated_at)
                VALUES (?, ?, now(), true, NULL, ?, now())
                ON CONFLICT DO NOTHING
                """, orderId, legacyOrderId, legacyStatus) == 1;
    }

    /** Имя и телефон покупателя мини-аппа — для карточки заказа у заведения. */
    public record LegacyCustomer(String name, String phone) {}

    public void saveCustomer(UUID customerId, long legacyUserId, String name, String phone) {
        jdbc.update("""
                INSERT INTO orders.legacy_customers (customer_id, legacy_user_id, name, phone, updated_at)
                VALUES (?, ?, left(?, 200), left(?, 40), now())
                ON CONFLICT (customer_id) DO UPDATE
                   SET name = coalesce(excluded.name, orders.legacy_customers.name),
                       phone = coalesce(excluded.phone, orders.legacy_customers.phone),
                       updated_at = now()
                """, customerId, legacyUserId, name, phone);
    }

    /** Покупатели мини-аппа среди перечисленных id. Таблицы ещё нет — пусто. */
    public java.util.Map<UUID, LegacyCustomer> customers(java.util.Collection<UUID> customerIds) {
        java.util.Map<UUID, LegacyCustomer> out = new java.util.HashMap<>();
        if (customerIds.isEmpty()) return out;
        try {
            jdbc.query("SELECT customer_id, name, phone FROM orders.legacy_customers WHERE customer_id = ANY(?)",
                    ps -> ps.setArray(1, ps.getConnection().createArrayOf("uuid", customerIds.toArray())),
                    rs -> { out.put((UUID) rs.getObject(1), new LegacyCustomer(rs.getString(2), rs.getString(3))); });
        } catch (org.springframework.dao.DataAccessException e) {
            return java.util.Map.of();
        }
        return out;
    }

    /** Какие из заказов старой БД уже привязаны к заказам новой платформы. */
    public java.util.Set<Long> known(java.util.Collection<Long> legacyOrderIds) {
        if (legacyOrderIds.isEmpty()) return java.util.Set.of();
        return new java.util.HashSet<>(jdbc.query(
                "SELECT legacy_order_id FROM orders.legacy_synced_orders WHERE legacy_order_id = ANY(?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("bigint", legacyOrderIds.toArray())),
                (rs, i) -> rs.getLong(1)));
    }

    /** Боксы новой платформы, выгруженные в старую БД: товар → бокс. Таблицы нет — пусто. */
    public java.util.Map<Long, UUID> linkedBoxes() {
        java.util.Map<Long, UUID> out = new java.util.HashMap<>();
        try {
            jdbc.query("SELECT product_id, box_id FROM orders.legacy_box_links",
                    rs -> { out.put(rs.getLong(1), (UUID) rs.getObject(2)); });
        } catch (org.springframework.dao.DataAccessException e) {
            return java.util.Map.of();
        }
        return out;
    }

    public boolean orderExists(UUID orderId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM orders.orders WHERE id = ?", Integer.class, orderId);
        return n != null && n > 0;
    }

    /** Связи, по которым ещё есть что синхронизировать. */
    public List<Link> unsettled(int limit) {
        return jdbc.query("""
                SELECT l.order_id, l.legacy_order_id, o.status, l.pushed_status, l.legacy_status, l.pickup_code_pushed,
                       o.order_code, o.payment_method
                  FROM orders.legacy_synced_orders l
                  JOIN orders.orders o ON o.id = l.order_id
                 WHERE l.managed AND NOT l.settled
                 ORDER BY l.synced_at
                 LIMIT ?
                """, (rs, i) -> new Link(
                        (UUID) rs.getObject(1), rs.getLong(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getBoolean(6),
                        rs.getString(7), rs.getString(8)),
                limit);
    }

    public void markPushed(UUID orderId, String pushedStatus, String legacyStatus,
                           boolean codePushed, boolean settled) {
        jdbc.update("""
                UPDATE orders.legacy_synced_orders
                   SET pushed_status = ?, legacy_status = coalesce(?, legacy_status),
                       pickup_code_pushed = pickup_code_pushed OR ?, settled = ?, updated_at = now(),
                       last_error = NULL
                 WHERE order_id = ?
                """, pushedStatus, legacyStatus, codePushed, settled, orderId);
    }

    public void markError(UUID orderId, String error) {
        jdbc.update("""
                UPDATE orders.legacy_synced_orders
                   SET last_error = left(?, 500), attempts = attempts + 1, updated_at = now()
                 WHERE order_id = ?
                """, error, orderId);
    }

    /**
     * Товар старой БД, в который выгружен бокс новой платформы; пусто — бокс
     * не выгружался. Таблицу ведёт скрипт синхронизации (legacy_box_links).
     */
    public java.util.Optional<Long> productOfBox(java.util.UUID boxId) {
        if (boxId == null) return java.util.Optional.empty();
        try {
            java.util.List<Long> ids = jdbc.queryForList(
                    "SELECT product_id FROM orders.legacy_box_links WHERE box_id = ?", Long.class, boxId);
            return ids.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(ids.get(0));
        } catch (org.springframework.dao.DataAccessException e) {
            // Таблицы ещё нет (миграция не дошла) — выгруженных боксов тоже нет.
            return java.util.Optional.empty();
        }
    }
}
