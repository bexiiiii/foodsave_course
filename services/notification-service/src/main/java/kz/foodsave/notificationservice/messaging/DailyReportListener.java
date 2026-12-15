package kz.foodsave.notificationservice.messaging;

import kz.foodsave.notificationservice.application.DailyReportDelivery;
import kz.foodsave.notificationservice.config.RabbitTopology;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;

/**
 * Ежедневный отчёт от analytics-service ({@code admin.daily.report}) → Telegram и почта.
 * Повторная доставка того же сообщения (рестарт посреди обработки) не шлёт отчёт
 * второй раз — ключ по eventId в Redis. Ручная отправка из админки — новое событие,
 * поэтому проходит.
 */
@Component
public class DailyReportListener {

    private static final Logger log = LoggerFactory.getLogger(DailyReportListener.class);

    private final DailyReportDelivery delivery;
    private final StringRedisTemplate redis;

    public DailyReportListener(DailyReportDelivery delivery, StringRedisTemplate redis) {
        this.delivery = delivery;
        this.redis = redis;
    }

    @RabbitListener(queues = RabbitTopology.ADMIN_DAILY_REPORT_QUEUE)
    public void onDailyReport(FoodSaveEvent<Object> envelope) {
        try {
            if (!(envelope.payload() instanceof Map<?, ?> p)) {
                log.warn("daily report event {} without payload", envelope.eventId());
                return;
            }
            if (!firstDelivery(envelope.eventId())) return;
            delivery.deliver(str(p.get("date")), str(p.get("subject")), str(p.get("html")), str(p.get("text")),
                    str(p.get("emailHtml")));
        } catch (Exception e) {
            log.warn("daily report handling failed: {}", e.getMessage());
        }
    }

    private boolean firstDelivery(String eventId) {
        if (eventId == null) return true;
        try {
            Boolean first = redis.opsForValue().setIfAbsent("notify:daily-report:" + eventId, "1", Duration.ofDays(2));
            return Boolean.TRUE.equals(first);
        } catch (Exception e) {
            return true; // Redis недоступен — лучше дубль, чем потерянный отчёт
        }
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
