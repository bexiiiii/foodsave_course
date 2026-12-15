package kz.foodsave.analyticsservice.messaging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.analyticsservice.application.AnalyticsService;
import kz.foodsave.analyticsservice.application.PostHogPublisher;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.box.BoxCreatedEvent;
import kz.foodsave.shared.domain.event.order.OrderCreatedEvent;
import kz.foodsave.shared.domain.event.order.OrderStatusChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Component
public class OrderEventListener {

    private static final Logger log = LoggerFactory.getLogger(OrderEventListener.class);

    private final AnalyticsService analytics;
    private final PostHogPublisher postHog;
    private final ObjectMapper mapper;

    public OrderEventListener(AnalyticsService analytics, PostHogPublisher postHog, ObjectMapper mapper) {
        this.analytics = analytics;
        this.postHog = postHog;
        this.mapper = mapper;
    }

    @RabbitListener(queues = "analytics.order.created")
    public void onOrderCreated(FoodSaveEvent<Object> envelope) {
        try {
            OrderCreatedEvent ev = mapper.convertValue(envelope.payload(),
                    new TypeReference<OrderCreatedEvent>() {});
            // Из события у нас нет split-сумм; для аналитики на этом этапе используем total
            // и считаем partner_amount = total (split рассчитывается в payment-service).
            // В реальном продакшене тут будет PaymentCompletedEvent с реальными суммами.
            BigDecimal total = ev.totalAmount() == null ? BigDecimal.ZERO : ev.totalAmount();
            analytics.onOrderCreated(
                    UUID.fromString(ev.orderId()),
                    UUID.fromString(ev.partnerId()),
                    UUID.fromString(ev.customerId()),
                    UUID.fromString(ev.boxId()),
                    ev.quantity() == null || ev.quantity() <= 0 ? 1 : ev.quantity(),
                    total,
                    total, BigDecimal.ZERO,
                    Instant.now(), ev.checkoutId()
            );
            postHog.capture("ORDER_CREATED", UUID.fromString(ev.customerId()), java.util.Map.of(
                    "order_id", ev.orderId(),
                    "box_id", ev.boxId(),
                    "partner_id", ev.partnerId(),
                    "checkout_id", ev.checkoutId() == null ? "" : ev.checkoutId(),
                    "quantity", ev.quantity() == null || ev.quantity() <= 0 ? 1 : ev.quantity(),
                    "total_amount", total
            ));
        } catch (Exception e) {
            log.warn("analytics order.created failed: {}", e.getMessage());
            throw e;
        }
    }

    @RabbitListener(queues = "analytics.order.completed")
    public void onCompleted(FoodSaveEvent<Object> envelope) {
        applyStatus(envelope);
    }

    @RabbitListener(queues = "analytics.order.cancelled")
    public void onCancelled(FoodSaveEvent<Object> envelope) {
        applyStatus(envelope);
    }

    @RabbitListener(queues = "analytics.box.created")
    public void onBoxCreated(FoodSaveEvent<Object> envelope) {
        try {
            BoxCreatedEvent ev = mapper.convertValue(envelope.payload(),
                    new TypeReference<BoxCreatedEvent>() {});
            analytics.onBoxCreated(
                    UUID.fromString(ev.boxId()),
                    UUID.fromString(ev.partnerId()),
                    ev.price() == null ? java.math.BigDecimal.ZERO : ev.price(),
                    ev.quantity(),
                    ev.pickupWindowStart(),
                    ev.pickupWindowEnd(),
                    ev.createdAt() == null ? java.time.Instant.now() : ev.createdAt()
            );
        } catch (Exception e) {
            log.warn("analytics box.created failed: {}", e.getMessage());
            throw e;
        }
    }

    private void applyStatus(FoodSaveEvent<Object> envelope) {
        try {
            OrderStatusChangedEvent ev = mapper.convertValue(envelope.payload(),
                    new TypeReference<OrderStatusChangedEvent>() {});
            analytics.onOrderStatusChanged(UUID.fromString(ev.orderId()), ev.newStatus());
            if ("COMPLETED".equals(ev.newStatus())) {
                postHog.capture("ORDER_FULFILLED", UUID.fromString(ev.customerId()), java.util.Map.of(
                        "order_id", ev.orderId(),
                        "partner_id", ev.partnerId() == null ? "" : ev.partnerId(),
                        "checkout_id", ev.checkoutId() == null ? "" : ev.checkoutId()
                ));
            } else if (ev.newStatus() != null && (ev.newStatus().startsWith("CANCELLED")
                    || "NO_SHOW".equals(ev.newStatus()) || "EXPIRED".equals(ev.newStatus()))) {
                postHog.capture("ORDER_CANCELLED", UUID.fromString(ev.customerId()), java.util.Map.of(
                        "order_id", ev.orderId(),
                        "partner_id", ev.partnerId() == null ? "" : ev.partnerId(),
                        "status", ev.newStatus(),
                        "cancelled_by", ev.cancelledBy() == null ? "" : ev.cancelledBy(),
                        "cancel_reason", ev.cancelReason() == null ? "" : ev.cancelReason(),
                        "checkout_id", ev.checkoutId() == null ? "" : ev.checkoutId()
                ));
            }
        } catch (Exception e) {
            log.warn("analytics status change failed: {}", e.getMessage());
            throw e;
        }
    }
}
