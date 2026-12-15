package kz.foodsave.loyaltyservice.messaging;

import kz.foodsave.loyaltyservice.application.LoyaltyService;
import kz.foodsave.loyaltyservice.config.RabbitTopology;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * Возврат бонусов при одобренном refund (если returnBonuses=true):
 * начисляем cashback% от возвращённой суммы как BONUS_REFUND.
 */
@Component
public class RefundBonusListener {

    private static final Logger log = LoggerFactory.getLogger(RefundBonusListener.class);

    private final LoyaltyService loyalty;

    public RefundBonusListener(LoyaltyService loyalty) {
        this.loyalty = loyalty;
    }

    @RabbitListener(queues = RabbitTopology.REFUND_BONUS_QUEUE)
    public void onRefundApproved(FoodSaveEvent<Object> envelope) {
        if (!(envelope.payload() instanceof Map<?, ?> payload)) return;
        if (!"true".equalsIgnoreCase(str(payload.get("returnBonuses")))) return;

        String userIdStr = str(payload.get("userId"));
        String amountStr = str(payload.get("amountCents"));
        if (userIdStr == null || amountStr == null) {
            log.warn("refund.approved (loyalty) missing userId/amountCents: {}", payload);
            return;
        }
        try {
            String orderIdStr = str(payload.get("orderId"));
            loyalty.creditRefundBonus(UUID.fromString(userIdStr),
                    orderIdStr == null ? null : UUID.fromString(orderIdStr), Long.parseLong(amountStr));
        } catch (RuntimeException e) {
            log.warn("creditRefundBonus failed: {}", e.getMessage());
        }
    }

    private static String str(Object o) { return o == null ? null : o.toString(); }
}
