package kz.foodsave.orderservice.legacy;

import kz.foodsave.orderservice.application.OrderService;
import kz.foodsave.orderservice.domain.Order;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Двусторонняя синхронизация статусов заказов «новое приложение ↔ старый бэкенд».
 *
 * <ul>
 *   <li>новое → старое: подтверждение (с кодом выдачи), «собран», выдача, отмены, no-show;</li>
 *   <li>старое → новое: заведение в mini-app/старой админке выдало, собрало или отменило;</li>
 *   <li>сироты: заказ в старой БД есть, а в новой нет (откат транзакции создания) —
 *       отменяем и возвращаем остаток.</li>
 * </ul>
 * Каждая операция идемпотентна (условные UPDATE по текущему статусу), поэтому
 * повторный прогон после сбоя безопасен.
 */
@Component
public class LegacyOrderReconciler {

    private static final Logger log = LoggerFactory.getLogger(LegacyOrderReconciler.class);
    private static final Set<String> NEW_ACTIVE = Set.of("PENDING", "CONFIRMED", "READY");

    private final LegacyBridge bridge;
    private final LegacyOrderLinks links;
    private final OrderService orders;

    public LegacyOrderReconciler(LegacyBridge bridge, LegacyOrderLinks links, OrderService orders) {
        this.bridge = bridge;
        this.links = links;
        this.orders = orders;
    }

    @Scheduled(fixedDelayString = "${foodsave.legacy.reconcile-interval-ms:5000}",
               initialDelayString = "${foodsave.legacy.reconcile-initial-delay-ms:20000}")
    public void reconcile() {
        if (!bridge.isEnabled()) return;
        try {
            syncStatuses();
        } catch (Exception e) {
            log.warn("legacy status sync failed: {}", e.getMessage());
        }
        try {
            importMiniAppOrders();
        } catch (Exception e) {
            log.warn("legacy mini-app order import failed: {}", e.getMessage());
        }
        try {
            sweepOrphans();
        } catch (Exception e) {
            log.warn("legacy orphan sweep failed: {}", e.getMessage());
        }
    }

    void syncStatuses() {
        List<LegacyOrderLinks.Link> pending = links.unsettled(200);
        if (pending.isEmpty()) return;
        Map<Long, String> legacy = bridge.statuses(pending.stream().map(LegacyOrderLinks.Link::legacyOrderId).toList());
        for (LegacyOrderLinks.Link link : pending) {
            try {
                syncOne(link, legacy.get(link.legacyOrderId()));
            } catch (Exception e) {
                log.warn("legacy sync of order {} (legacy #{}) failed: {}",
                        link.orderId(), link.legacyOrderId(), e.getMessage());
                links.markError(link.orderId(), e.getMessage());
            }
        }
    }

    private void syncOne(LegacyOrderLinks.Link link, String legacyStatus) {
        String newStatus = link.newStatus();
        boolean newActive = NEW_ACTIVE.contains(newStatus);
        if (legacyStatus == null) {
            links.markError(link.orderId(), "legacy order #" + link.legacyOrderId() + " not found");
            return;
        }
        boolean legacyActive = LegacyBridge.LEGACY_ACTIVE.contains(legacyStatus);

        // 1. Заведение закрыло заказ в старом бэкенде раньше нас — переносим в новое приложение.
        if (!legacyActive && newActive) {
            Order o = orders.applyLegacyStatus(link.orderId(), legacyStatus);
            String now = o.getStatus().name();
            links.markPushed(link.orderId(), now, legacyStatus, link.pickupCodePushed(), !NEW_ACTIVE.contains(now));
            log.info("order {} ← legacy #{} {}: now {}", link.orderId(), link.legacyOrderId(), legacyStatus, now);
            return;
        }
        if ("READY_FOR_PICKUP".equals(legacyStatus) && "CONFIRMED".equals(newStatus)) {
            Order o = orders.applyLegacyStatus(link.orderId(), legacyStatus);
            links.markPushed(link.orderId(), o.getStatus().name(), legacyStatus, link.pickupCodePushed(), false);
            return;
        }

        // 2. Новое → старое.
        boolean needCode = !link.pickupCodePushed() && link.orderCode() != null
                && ("CONFIRMED".equals(newStatus) || "READY".equals(newStatus));
        if (!newStatus.equals(link.pushedStatus()) || needCode) {
            String target = toLegacy(newStatus);
            Boolean paid = "CONFIRMED".equals(newStatus) && !"CASH".equalsIgnoreCase(link.paymentMethod()) ? Boolean.TRUE : null;
            String after = bridge.applyStatus(link.legacyOrderId(), target, needCode ? link.orderCode() : null,
                    paid, actorFor(newStatus), "Foodsave APP: " + newStatus);
            links.markPushed(link.orderId(), newStatus, after, needCode, !newActive);
            log.info("order {} → legacy #{} {} (legacy now {})", link.orderId(), link.legacyOrderId(), target, after);
        } else if (!newActive) {
            links.markPushed(link.orderId(), newStatus, legacyStatus, link.pickupCodePushed(), true);
        }
    }

    /** Заказ не удалось перенести — следующая попытка не раньше этого времени (иначе лог каждые 5 секунд). */
    private final Map<Long, java.time.Instant> importRetryAt = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Бокс новой платформы купили в мини-аппе: остаток уже забрала синхронизация, а самого
     * заказа в новой базе нет — заведение видит «распродано» без брони. Заводим заказ здесь;
     * дальше его статусы сверяются как у любого заказа моста.
     */
    void importMiniAppOrders() {
        Map<Long, UUID> boxes = new java.util.HashMap<>(links.linkedBoxes());
        List<LegacyBridge.MiniAppOrder> found = new java.util.ArrayList<>(
                boxes.isEmpty() ? List.<LegacyBridge.MiniAppOrder>of() : bridge.miniAppOrders(boxes.keySet()));
        // Заказы на собственные товары старой системы: в новой платформе у товара есть зеркальный бокс,
        // а заказа не было — заведение в новом приложении таких заказов не видело.
        for (LegacyBridge.MiniAppOrder o : bridge.miniAppOrdersOnOwnProducts(List.copyOf(boxes.keySet()))) {
            boxes.putIfAbsent(o.productId(), LegacyBridge.mirrorBoxId(o.productId()));
            found.add(o);
        }
        if (found.isEmpty()) return;
        Set<Long> known = links.known(found.stream().map(LegacyBridge.MiniAppOrder::legacyOrderId).toList());
        java.time.Instant now = java.time.Instant.now();
        for (LegacyBridge.MiniAppOrder o : found) {
            if (known.contains(o.legacyOrderId())) continue;
            java.time.Instant retryAt = importRetryAt.get(o.legacyOrderId());
            if (retryAt != null && now.isBefore(retryAt)) continue;
            try {
                Order created = orders.importLegacyOrder(o, boxes.get(o.productId()));
                importRetryAt.remove(o.legacyOrderId());
                // Номер заказа мини-аппа в лог не пишем: он же код выдачи.
                log.info("legacy mini-app order #{} imported as order {} for partner {}",
                        o.legacyOrderId(), created.getId(), created.getPartnerId());
            } catch (kz.foodsave.shared.domain.exception.NotFoundException e) {
                // Зеркального бокса нет: заведение исключено из синхронизации или товар ещё не доехал.
                // Повторяем редко — такие заказы иначе писали бы в лог каждые пять минут три дня подряд.
                importRetryAt.put(o.legacyOrderId(), now.plus(Duration.ofHours(1)));
                log.info("legacy mini-app order #{} skipped: no box for product {}", o.legacyOrderId(), o.productId());
            } catch (Exception e) {
                importRetryAt.put(o.legacyOrderId(), now.plus(Duration.ofMinutes(5)));
                log.warn("legacy mini-app order #{} not imported: {}", o.legacyOrderId(), e.getMessage());
            }
        }
    }

    /** Заказ создан в старой БД, а транзакция нового бэкенда откатилась и компенсация не дошла. */
    void sweepOrphans() {
        Map<Long, UUID> active = bridge.activeAppOrdersOlderThan(Duration.ofMinutes(2));
        for (var e : active.entrySet()) {
            if (!links.orderExists(e.getValue())) {
                bridge.cancelOrphan(e.getKey(), "Заказ не создан в приложении Foodsave (откат)");
                log.warn("legacy orphan order #{} (app order {}) cancelled, stock returned", e.getKey(), e.getValue());
            }
        }
    }

    static String toLegacy(String newStatus) {
        return switch (newStatus) {
            case "PENDING" -> "CREATED";
            case "CONFIRMED" -> "CONFIRMED";
            case "READY" -> "READY_FOR_PICKUP";
            case "COMPLETED" -> "COMPLETED";
            case "CANCELLED", "CANCELLED_EARLY", "CANCELLED_LATE" -> "CANCELLED_BY_USER";
            case "EXPIRED" -> "EXPIRED";
            case "NO_SHOW" -> "NO_SHOW";
            case "PARTNER_CANCELLED" -> "CANCELLED_BY_PARTNER";
            default -> throw new IllegalArgumentException("unknown order status " + newStatus);
        };
    }

    private static String actorFor(String newStatus) {
        return switch (newStatus) {
            case "CANCELLED", "CANCELLED_EARLY", "CANCELLED_LATE" -> "USER";
            case "PARTNER_CANCELLED" -> "PARTNER";
            default -> "SYSTEM";
        };
    }
}
