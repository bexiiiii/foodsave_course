package kz.foodsave.adminplatform.messaging;

import kz.foodsave.adminplatform.application.ModerationService;
import kz.foodsave.adminplatform.config.ModerationTopology;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/** Кладёт диспуты в единую очередь модерации. (Другие источники — review/story/banner/partner —
 *  публикуют свои moderation-события аналогично; здесь подписан dispute.opened.) */
@Component
public class ModerationListener {

    private static final Logger log = LoggerFactory.getLogger(ModerationListener.class);

    private final ModerationService moderation;

    public ModerationListener(ModerationService moderation) {
        this.moderation = moderation;
    }

    @RabbitListener(queues = ModerationTopology.Q_DISPUTE)
    public void onDispute(FoodSaveEvent<Object> envelope) {
        if (!(envelope.payload() instanceof Map<?, ?> p)) return;
        String orderId = str(p.get("orderId"));
        String reason = str(p.get("reason"));
        UUID objId = orderId == null ? null : safeUuid(orderId);
        moderation.enqueue("DISPUTE", objId,
                "Спор по заказу " + (orderId == null ? "" : orderId),
                "Причина: " + (reason == null ? "—" : reason),
                "dispute.opened");
        log.debug("moderation: dispute enqueued for order {}", orderId);
    }

    private static String str(Object o) { return o == null ? null : o.toString(); }
    private static UUID safeUuid(String s) {
        try { return UUID.fromString(s); } catch (Exception e) { return null; }
    }
}
