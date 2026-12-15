package kz.foodsave.orderservice.messaging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.orderservice.application.OrderService;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.payment.PaymentCompletedEvent;
import kz.foodsave.shared.domain.event.payment.PaymentFailedEvent;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Заказ ждёт денег: до payment.completed он PENDING, без кода выдачи.
 *
 * <p>Очереди свои ({@code *.order}), а не общие payment.completed/payment.failed —
 * последние принадлежат notification-service, и на общей очереди сервисы
 * растащили бы события друг у друга.</p>
 */
@Component
public class PaymentEventListeners {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventListeners.class);

    private final OrderService orders;
    private final ObjectMapper mapper;

    public PaymentEventListeners(OrderService orders, ObjectMapper mapper) {
        this.orders = orders;
        this.mapper = mapper;
    }

    @RabbitListener(queues = OrderPaymentQueues.PAYMENT_COMPLETED)
    public void onPaymentCompleted(FoodSaveEvent<Object> envelope) {
        try {
            PaymentCompletedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
            orders.onPaymentSucceeded(UUID.fromString(ev.orderId()), parseId(ev.paymentId()));
        } catch (Exception e) {
            log.error("payment.completed handling failed: {}", e.getMessage(), e);
            throw e;   // в DLQ — деньги списаны, заказ обязан подтвердиться
        }
    }

    @RabbitListener(queues = OrderPaymentQueues.PAYMENT_FAILED)
    public void onPaymentFailed(FoodSaveEvent<Object> envelope) {
        try {
            PaymentFailedEvent ev = mapper.convertValue(envelope.payload(), new TypeReference<>() {});
            String reason = ev.reason() == null || ev.reason().isBlank() ? "payment_failed" : ev.reason();
            orders.onPaymentAborted(UUID.fromString(ev.orderId()), reason);
        } catch (Exception e) {
            // Бронь всё равно снимет UnpaidOrderSweeper — в DLQ не гоним.
            log.warn("payment.failed handling failed: {}", e.getMessage());
        }
    }

    private static UUID parseId(String s) {
        try { return s == null ? null : UUID.fromString(s); }
        catch (IllegalArgumentException e) { return null; }
    }

    /** Имена очередей order-service на обмене {@link RabbitExchanges#PAYMENT_EVENTS}. */
    public static final class OrderPaymentQueues {
        public static final String PAYMENT_COMPLETED = "payment.completed.order";
        public static final String PAYMENT_FAILED    = "payment.failed.order";
        private OrderPaymentQueues() {}
    }
}
