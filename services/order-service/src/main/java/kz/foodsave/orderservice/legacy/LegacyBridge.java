package kz.foodsave.orderservice.legacy;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Мост к старому бэкенду (Telegram mini-app, БД {@code foodsave} на <legacy-db-host>).
 *
 * <p>Единый источник правды по остатку: для боксов, пришедших из старого бэкенда
 * (id {@code 00000000-0000-0000-0002-<productId>}), остаток принадлежит старой БД.
 * Поэтому заказ из нового приложения сначала атомарно резервирует товар там —
 * тем же условным UPDATE, что делает {@code ProductService.decreaseStockWithLock}
 * старого бэкенда (строковая блокировка Postgres сериализует нас с mini-app),
 * — и в той же транзакции создаёт заказ, который заведение видит в mini-app/админке.
 * Не удалось зарезервировать или старая БД недоступна — заказ в новом приложении
 * не создаётся (fail closed): лучше «нет в наличии», чем один бокс двум людям.</p>
 *
 * <p>DataSource намеренно не Spring-бин: второй бин типа DataSource отключил бы
 * автоконфигурацию основной БД order-service.</p>
 */
@Component
public class LegacyBridge {

    private static final Logger log = LoggerFactory.getLogger(LegacyBridge.class);

    public static final String PARTNER_PREFIX = "00000000-0000-0000-0001-";
    public static final String BOX_PREFIX = "00000000-0000-0000-0002-";
    public static final String ACQUISITION_SOURCE = "Foodsave APP";
    static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DDMM_HHMM = DateTimeFormatter.ofPattern("dd.MM HH:mm");

    /** Статусы старого бэкенда, в которых заказ ещё «живой» и держит резерв. */
    static final Set<String> LEGACY_ACTIVE = Set.of(
            "CREATED", "PENDING", "CONFIRMED", "PREPARING", "READY_FOR_PICKUP");
    static final Set<String> LEGACY_CANCELLATION = Set.of(
            "CANCELLED", "CANCELLED_BY_USER", "CANCELLED_BY_PARTNER", "EXPIRED", "NO_SHOW", "REJECTED");
    static final Set<String> LEGACY_FULFILLED = Set.of("PICKED_UP", "COMPLETED", "DELIVERED");

    private final boolean enabled;
    private final String url;
    private final String username;
    private final String password;

    private volatile HikariDataSource legacyDs;
    private volatile JdbcTemplate legacyJdbc;
    private volatile TransactionTemplate legacyTx;

    public LegacyBridge(@Value("${foodsave.legacy.enabled:false}") boolean enabled,
                        @Value("${foodsave.legacy.db.url:}") String url,
                        @Value("${foodsave.legacy.db.username:}") String username,
                        @Value("${foodsave.legacy.db.password:}") String password) {
        this.enabled = enabled && url != null && !url.isBlank();
        this.url = url;
        this.username = username;
        this.password = password;
        if (enabled && !this.enabled) {
            log.error("foodsave.legacy.enabled=true, но foodsave.legacy.db.url пуст — мост выключен, "
                    + "боксы старого бэкенда продаваться не будут");
        }
    }

    public boolean isEnabled() { return enabled; }

    public static boolean isLegacyBox(UUID boxId) {
        return boxId != null && boxId.toString().startsWith(BOX_PREFIX);
    }

    static long legacyNumericId(UUID id) {
        return Long.parseLong(id.toString().substring(BOX_PREFIX.length()));
    }

    /** Данные покупателя, которые заведение увидит в старой админке. */
    public record Customer(UUID id, String firstName, String lastName, String phone, String email) {}

    /** Резерв не удался: товар распродан/снят/истёк в старом бэкенде. */
    public static class StockUnavailableException extends RuntimeException {
        public StockUnavailableException(String message) { super(message); }
    }

    /**
     * Атомарно: резерв остатка + заказ + позиция + история в старой БД.
     * Вызывается внутри транзакции создания заказа нового бэкенда, до его коммита.
     *
     * @return id заказа в старой БД
     * @throws StockUnavailableException товара больше нет
     * @throws RuntimeException          старая БД недоступна (вызывающий обязан fail closed)
     */
    public long reserve(UUID orderId, UUID boxId, UUID partnerId, int quantity, BigDecimal total,
                        Instant pickupStart, Instant pickupEnd, String paymentMethod, Customer customer) {
        return reserve(orderId, legacyNumericId(boxId), partnerId, quantity, total, pickupStart, pickupEnd,
                paymentMethod, customer);
    }

    /**
     * То же для бокса, который создан на новой платформе и выгружен в старую БД:
     * товар известен по таблице связей, а не по id бокса.
     */
    public long reserve(UUID orderId, long productId, UUID partnerId, int quantity, BigDecimal total,
                        Instant pickupStart, Instant pickupEnd, String paymentMethod, Customer customer) {
        if (!enabled) throw new IllegalStateException("legacy bridge disabled");
        Long expectedStoreId = partnerId != null && partnerId.toString().startsWith(PARTNER_PREFIX)
                ? Long.parseLong(partnerId.toString().substring(PARTNER_PREFIX.length())) : null;

        return tx().execute(status -> {
            JdbcTemplate j = jdbc();
            // 1. Резерв — повторяет ProductAvailability.isAvailable + decreaseStockWithLock старого бэкенда.
            List<Long> stores = j.queryForList("""
                    UPDATE products p
                       SET available_quantity = p.available_quantity - ?,
                           stock_quantity     = p.available_quantity - ?,
                           reserved_quantity  = p.reserved_quantity + ?,
                           status = CASE WHEN p.available_quantity - ? = 0 THEN 'OUT_OF_STOCK' ELSE p.status END,
                           updated_at = LOCALTIMESTAMP
                      FROM stores s
                     WHERE p.id = ? AND s.id = p.store_id
                       AND p.active AND p.status = 'AVAILABLE' AND p.available_quantity >= ?
                       AND s.active AND s.status = 'ACTIVE'
                       AND (p.expiry_date IS NULL OR p.expiry_date::date > LOCALTIMESTAMP::date)
                       AND (p.sales_end_at IS NULL OR p.sales_end_at > LOCALTIMESTAMP)
                       AND (p.pickup_end_at IS NULL OR p.pickup_end_at > LOCALTIMESTAMP)
                    RETURNING p.store_id
                    """, Long.class, quantity, quantity, quantity, quantity, productId, quantity);
            if (stores.isEmpty()) {
                throw new StockUnavailableException("legacy product " + productId + " not available for qty " + quantity);
            }
            long storeId = stores.get(0);
            if (expectedStoreId != null && expectedStoreId != storeId) {
                // бокс в новой БД привязан не к тому заведению — не продаём, откатываем резерв
                throw new StockUnavailableException("legacy product " + productId + " belongs to store "
                        + storeId + ", new box points to " + expectedStoreId);
            }

            long userId = findOrCreateUser(j, customer);
            // contact_phone в старой БД NOT NULL. Покупатель по email/Apple может быть без
            // телефона — пишем это прямо, а не выдуманный номер, который заведение станет набирать.
            String phone = blankTo(customer.phone(), "не указан");
            BigDecimal unit = total.divide(BigDecimal.valueOf(quantity), 2, RoundingMode.HALF_UP);
            String legacyPayment = "CASH".equalsIgnoreCase(paymentMethod) ? "CASH" : "CREDIT_CARD";

            Long legacyOrderId = j.queryForObject("""
                    INSERT INTO orders (user_id, store_id, order_number, status, payment_method, payment_status,
                                        contact_phone, delivery_type, subtotal, total,
                                        acquisition_source, delivery_notes, start_param,
                                        reservation_expires_at, status_actor_type, legacy_fulfilled,
                                        created_at, updated_at)
                    VALUES (?, ?, ?, 'CREATED', ?, 'PENDING', ?, 'PICKUP', ?, ?, ?, ?, ?, ?, 'USER', false,
                            LOCALTIMESTAMP, LOCALTIMESTAMP)
                    RETURNING id
                    """, Long.class,
                    userId, storeId, orderNumber(orderId), legacyPayment, phone, total, total,
                    ACQUISITION_SOURCE, notes(quantity, pickupStart, pickupEnd, null, customer),
                    orderId.toString(), toLegacyTs(pickupEnd));

            j.update("""
                    INSERT INTO order_items (order_id, product_id, quantity, unit_price, total_price, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, LOCALTIMESTAMP, LOCALTIMESTAMP)
                    """, legacyOrderId, productId, quantity, unit, total);
            history(j, legacyOrderId, null, "CREATED", "USER", userId);
            return legacyOrderId;
        });
    }

    /**
     * Компенсация: заказ нового бэкенда не закоммитился (или его нет) —
     * отменяем заказ в старой БД и возвращаем остаток. Идемпотентно.
     */
    public void cancelOrphan(long legacyOrderId, String reason) {
        applyStatus(legacyOrderId, "CANCELLED", null, null, "SYSTEM", reason);
    }

    /**
     * Переносит статус в старую БД. Если заказ там уже завершён/отменён — ничего не делает
     * (старый бэкенд уже вернул/списал остаток сам). Остаток двигаем ровно так же,
     * как {@code ReservationStatusService} старого бэкенда.
     *
     * @return статус заказа в старой БД после операции (null — заказа нет)
     */
    public String applyStatus(long legacyOrderId, String newLegacyStatus, String pickupCode,
                              Boolean paid, String actorType, String reason) {
        if (!enabled) throw new IllegalStateException("legacy bridge disabled");
        return tx().execute(status -> {
            JdbcTemplate j = jdbc();
            List<Map<String, Object>> rows = j.queryForList(
                    "SELECT status, user_id, inventory_finalized_at FROM orders WHERE id = ? FOR UPDATE", legacyOrderId);
            if (rows.isEmpty()) return null;
            String prev = (String) rows.get(0).get("status");
            if (!LEGACY_ACTIVE.contains(prev)) return prev;              // уже терминальный — не трогаем
            if (prev.equals(newLegacyStatus) && pickupCode == null && paid == null) return prev;

            if (pickupCode != null) {
                j.update("""
                        UPDATE orders SET qr_code = ?,
                               delivery_notes = CASE WHEN delivery_notes LIKE '%Код выдачи%' THEN delivery_notes
                                                     ELSE coalesce(delivery_notes, '') || ' · Код выдачи: ' || ? END
                         WHERE id = ?
                        """, pickupCode, pickupCode, legacyOrderId);
            }
            if (Boolean.TRUE.equals(paid)) {
                j.update("UPDATE orders SET payment_status = 'PAID' WHERE id = ? AND payment_method <> 'CASH'", legacyOrderId);
            }
            if (!prev.equals(newLegacyStatus)) {
                String tsColumn = timestampColumn(newLegacyStatus);
                j.update("UPDATE orders SET status = ?, status_actor_type = ?, updated_at = LOCALTIMESTAMP"
                                + (tsColumn == null ? "" : ", " + tsColumn + " = LOCALTIMESTAMP")
                                + (LEGACY_CANCELLATION.contains(newLegacyStatus) ? ", cancellation_comment = ?" : "")
                                + " WHERE id = ?",
                        LEGACY_CANCELLATION.contains(newLegacyStatus)
                                ? new Object[]{newLegacyStatus, actorType, truncate(reason, 255), legacyOrderId}
                                : new Object[]{newLegacyStatus, actorType, legacyOrderId});

                if (LEGACY_CANCELLATION.contains(newLegacyStatus)) {
                    // restoreReservedStockIfNeeded
                    j.update("""
                            UPDATE products p
                               SET reserved_quantity  = GREATEST(0, p.reserved_quantity - i.quantity),
                                   available_quantity = p.available_quantity + i.quantity,
                                   stock_quantity     = p.available_quantity + i.quantity,
                                   status = CASE WHEN p.status = 'OUT_OF_STOCK' THEN 'AVAILABLE' ELSE p.status END,
                                   updated_at = LOCALTIMESTAMP
                              FROM order_items i
                             WHERE i.order_id = ? AND p.id = i.product_id
                            """, legacyOrderId);
                } else if (LEGACY_FULFILLED.contains(newLegacyStatus) && rows.get(0).get("inventory_finalized_at") == null) {
                    // finalizeReservedStockIfNeeded
                    j.update("""
                            UPDATE products p
                               SET reserved_quantity = GREATEST(0, p.reserved_quantity - i.quantity),
                                   sold_quantity     = p.sold_quantity + i.quantity,
                                   updated_at = LOCALTIMESTAMP
                              FROM order_items i
                             WHERE i.order_id = ? AND p.id = i.product_id
                            """, legacyOrderId);
                    j.update("UPDATE orders SET inventory_finalized_at = LOCALTIMESTAMP WHERE id = ?", legacyOrderId);
                }
                Object userId = rows.get(0).get("user_id");
                history(j, legacyOrderId, prev, newLegacyStatus, actorType,
                        userId == null ? null : ((Number) userId).longValue());
            }
            return newLegacyStatus;
        });
    }

    /** Заказ мини-аппа на товар, в который выгружен бокс новой платформы. */
    public record MiniAppOrder(long legacyOrderId, String orderNumber, String status, long productId,
                               int quantity, BigDecimal total, long userId,
                               String customerName, String customerPhone) {}

    /**
     * Живые заказы мини-аппа (не нашего приложения) на перечисленные товары за последние
     * три дня. Заведение таких заказов в новом приложении не видело: бокс «распродан»,
     * а брони нет. По одной строке на заказ — первая позиция из выгруженных боксов.
     */
    public List<MiniAppOrder> miniAppOrders(java.util.Collection<Long> productIds) {
        if (!enabled || productIds.isEmpty()) return List.of();
        return jdbc().query("""
                SELECT DISTINCT ON (o.id) o.id, o.order_number, o.status, i.product_id, i.quantity,
                       coalesce(i.total_price, o.total), o.user_id,
                       nullif(trim(coalesce(u.first_name, '') || ' ' || coalesce(u.last_name, '')), ''),
                       coalesce(nullif(trim(o.contact_phone), ''), u.phone)
                  FROM orders o
                  JOIN order_items i ON i.order_id = o.id
                  LEFT JOIN users u ON u.id = o.user_id
                 WHERE i.product_id = ANY(?)
                   AND o.acquisition_source IS DISTINCT FROM ?
                   AND o.status = ANY(?)
                   AND o.created_at > LOCALTIMESTAMP - interval '3 days'
                 ORDER BY o.id, i.id
                 LIMIT 100
                """,
                ps -> {
                    ps.setArray(1, ps.getConnection().createArrayOf("bigint", productIds.toArray()));
                    ps.setString(2, ACQUISITION_SOURCE);
                    ps.setArray(3, ps.getConnection().createArrayOf("varchar", LEGACY_ACTIVE.toArray()));
                },
                (rs, i) -> new MiniAppOrder(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                        rs.getInt(5), rs.getBigDecimal(6), rs.getLong(7), rs.getString(8), rs.getString(9)));
    }

    /**
     * Живые заказы мини-аппа за последние 12 часов на товары, которые НЕ являются выгруженными
     * боксами новой платформы, — то есть на собственные товары старой системы. В новой платформе
     * такой товар виден как зеркальный бокс ({@link #mirrorBoxId}), а заказа на него там нет:
     * заведение, работающее в новом приложении, его не видело вовсе.
     *
     * <p>Окно короче, чем у выгруженных боксов: в старой базе лежат незакрытые заказы прошлых дней,
     * и переносить их незачем — заведение получило бы уведомления о давно прошедших заказах.</p>
     */
    public List<MiniAppOrder> miniAppOrdersOnOwnProducts(java.util.Collection<Long> linkedProductIds) {
        if (!enabled) return List.of();
        return jdbc().query("""
                SELECT DISTINCT ON (o.id) o.id, o.order_number, o.status, i.product_id, i.quantity,
                       coalesce(i.total_price, o.total), o.user_id,
                       nullif(trim(coalesce(u.first_name, '') || ' ' || coalesce(u.last_name, '')), ''),
                       coalesce(nullif(trim(o.contact_phone), ''), u.phone)
                  FROM orders o
                  JOIN order_items i ON i.order_id = o.id
                  LEFT JOIN users u ON u.id = o.user_id
                 WHERE NOT (i.product_id = ANY(?))
                   AND o.acquisition_source IS DISTINCT FROM ?
                   AND o.status = ANY(?)
                   AND o.created_at > LOCALTIMESTAMP - interval '12 hours'
                 ORDER BY o.id, i.id
                 LIMIT 200
                """,
                ps -> {
                    ps.setArray(1, ps.getConnection().createArrayOf("bigint", linkedProductIds.toArray()));
                    ps.setString(2, ACQUISITION_SOURCE);
                    ps.setArray(3, ps.getConnection().createArrayOf("varchar", LEGACY_ACTIVE.toArray()));
                },
                (rs, i) -> new MiniAppOrder(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                        rs.getInt(5), rs.getBigDecimal(6), rs.getLong(7), rs.getString(8), rs.getString(9)));
    }

    /** Бокс новой платформы, которым синхронизация показывает товар старой системы. */
    public static UUID mirrorBoxId(long productId) {
        return UUID.fromString(BOX_PREFIX + String.format("%012d", productId));
    }

    /** Текущие статусы заказов в старой БД: legacyOrderId → status. */
    public Map<Long, String> statuses(List<Long> legacyOrderIds) {
        Map<Long, String> out = new HashMap<>();
        if (!enabled || legacyOrderIds.isEmpty()) return out;
        jdbc().query("SELECT id, status FROM orders WHERE id = ANY(?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("bigint", legacyOrderIds.toArray())),
                rs -> { out.put(rs.getLong(1), rs.getString(2)); });
        return out;
    }

    /** Живые заказы приложения в старой БД старше {@code olderThan}: legacyOrderId → id заказа нового бэкенда. */
    public Map<Long, UUID> activeAppOrdersOlderThan(java.time.Duration olderThan) {
        Map<Long, UUID> out = new HashMap<>();
        if (!enabled) return out;
        LocalDateTime before = LocalDateTime.now(ALMATY).minus(olderThan);
        jdbc().query("""
                SELECT id, start_param FROM orders
                 WHERE acquisition_source = ? AND status = ANY(?)
                   AND created_at < ? AND created_at > LOCALTIMESTAMP - interval '3 days'
                   AND start_param ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
                """,
                ps -> {
                    ps.setString(1, ACQUISITION_SOURCE);
                    ps.setArray(2, ps.getConnection().createArrayOf("varchar", LEGACY_ACTIVE.toArray()));
                    ps.setTimestamp(3, Timestamp.valueOf(before));
                },
                rs -> { out.put(rs.getLong(1), UUID.fromString(rs.getString(2))); });
        return out;
    }

    // ───────────────────────────── helpers ─────────────────────────────

    private long findOrCreateUser(JdbcTemplate j, Customer c) {
        // Почту в приложении не подтверждаем, поэтому по email чужой аккаунт
        // мини-аппа не ищем: совпадение только по телефону (он подтверждён кодом).
        // Иначе заводим отдельного пользователя на служебный адрес app_<id>.
        String email = ("app_" + c.id() + "@foodsave.kz").toLowerCase(Locale.ROOT);
        String phone = c.phone() == null || c.phone().isBlank() ? null : c.phone().trim();
        List<Long> found = phone != null
                ? j.queryForList("SELECT id FROM users WHERE phone = ? ORDER BY id LIMIT 1", Long.class, phone)
                : j.queryForList("SELECT id FROM users WHERE lower(email) = ? LIMIT 1", Long.class, email);
        if (!found.isEmpty()) return found.get(0);
        String first = blankTo(c.firstName(), "Клиент FoodSave");
        String last = c.lastName() == null ? "" : c.lastName().trim();
        return j.queryForObject("""
                INSERT INTO users (first_name, last_name, email, phone, role, active, enabled,
                                   is_telegram_user, blacklisted, password, registration_source,
                                   created_at, updated_at)
                VALUES (?, ?, ?, ?, 'CUSTOMER', true, true, false, false, 'APP_USER_NO_PASSWORD', 'FOODSAVE_APP',
                        LOCALTIMESTAMP, LOCALTIMESTAMP)
                ON CONFLICT (email) DO UPDATE SET updated_at = LOCALTIMESTAMP
                RETURNING id
                """, Long.class, first, last, email, phone);
    }

    private static void history(JdbcTemplate j, long legacyOrderId, String prev, String next,
                                String actorType, Long actorUserId) {
        j.update("""
                INSERT INTO order_status_history (actor_type, actor_user_id, order_id, new_status, previous_status,
                                                  metadata, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, '{"source":"foodsave-app"}', LOCALTIMESTAMP, LOCALTIMESTAMP)
                """, actorType,
                "USER".equals(actorType) ? actorUserId : null, legacyOrderId, next, prev);
    }

    private static String timestampColumn(String legacyStatus) {
        return switch (legacyStatus) {
            case "CONFIRMED" -> "confirmed_at";
            case "READY_FOR_PICKUP" -> "ready_for_pickup_at";
            case "PICKED_UP" -> "picked_up_at";
            case "COMPLETED", "DELIVERED" -> "completed_at";
            case "CANCELLED", "CANCELLED_BY_USER", "CANCELLED_BY_PARTNER" -> "cancelled_at";
            case "EXPIRED" -> "expired_at";
            case "NO_SHOW" -> "no_show_at";
            case "REJECTED" -> "rejected_at";
            default -> null;
        };
    }

    /** Номер, который видит заведение: уникален (из UUID заказа), а не код выдачи. */
    static String orderNumber(UUID orderId) {
        return "APP-" + orderId.toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
    }

    static String notes(int qty, Instant start, Instant end, String code, Customer c) {
        StringBuilder sb = new StringBuilder("Приложение Foodsave APP");
        String name = ((c.firstName() == null ? "" : c.firstName()) + " "
                + (c.lastName() == null ? "" : c.lastName())).trim();
        if (!name.isEmpty()) sb.append(" · Клиент: ").append(name);
        sb.append(" · Кол-во: ").append(qty);
        if (start != null && end != null) {
            sb.append(" · Выдача: ").append(DDMM_HHMM.format(start.atZone(ALMATY)))
              .append("–").append(HHMM.format(end.atZone(ALMATY)));
        }
        if (code != null) sb.append(" · Код выдачи: ").append(code);
        return sb.toString();
    }

    private static Timestamp toLegacyTs(Instant i) {
        return i == null ? null : Timestamp.valueOf(LocalDateTime.ofInstant(i, ALMATY));
    }

    private static String blankTo(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v.trim();
    }

    private static String truncate(String v, int max) {
        if (v == null) return null;
        return v.length() <= max ? v : v.substring(0, max);
    }

    private JdbcTemplate jdbc() {
        init();
        return legacyJdbc;
    }

    private TransactionTemplate tx() {
        init();
        return legacyTx;
    }

    private synchronized void init() {
        if (legacyDs != null) return;
        HikariConfig cfg = new HikariConfig();
        cfg.setPoolName("legacy-foodsave");
        cfg.setJdbcUrl(url);
        cfg.setUsername(username);
        cfg.setPassword(password);
        cfg.setMaximumPoolSize(4);
        cfg.setMinimumIdle(0);
        // Создание заказа ждёт старую БД синхронно — не держим покупателя дольше пары секунд.
        cfg.setConnectionTimeout(3000);
        cfg.setValidationTimeout(2000);
        cfg.addDataSourceProperty("options", "-c TimeZone=Asia/Almaty -c statement_timeout=5000 -c lock_timeout=3000");
        cfg.addDataSourceProperty("socketTimeout", "10");
        cfg.addDataSourceProperty("ApplicationName", "foodsave-order-service-bridge");
        HikariDataSource ds = new HikariDataSource(cfg);
        this.legacyJdbc = new JdbcTemplate(ds);
        this.legacyTx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        this.legacyDs = ds;
    }

    @PreDestroy
    void close() {
        if (legacyDs != null) legacyDs.close();
    }
}
