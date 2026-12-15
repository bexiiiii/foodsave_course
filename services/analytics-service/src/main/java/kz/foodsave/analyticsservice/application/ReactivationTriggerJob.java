package kz.foodsave.analyticsservice.application;

import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.customer.CustomerReactivationTriggerEvent;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Возврат без ручной работы маркетолога: 7, 14 и 30 дней после последнего заказа.
 * Считает здесь (данные уже лежат в order_facts), а отправляет notification-service —
 * он же выбирает конкретный бокс рядом и не шлёт один и тот же триггер дважды.
 *
 * <p>Окно — три дня [N, N+3): человек попадает в выборку три дня подряд. Если в первый
 * день пуш срезал лимит частоты или рядом не было подходящего бокса, он уйдёт на
 * второй или третий; раньше окно было суточным, и пропущенный день терял человека.</p>
 *
 * <p>Запуск в 16:00: к этому времени заведения выставили вечерние боксы (большинство
 * заказов — в 16–18 часов), а вечерняя подборка в 18:00 важнее и всё равно уйдёт.</p>
 */
@Component
public class ReactivationTriggerJob {

    private static final Logger log = LoggerFactory.getLogger(ReactivationTriggerJob.class);

    private final BiRepository bi;
    private final RabbitTemplate rabbit;

    public ReactivationTriggerJob(BiRepository bi, RabbitTemplate rabbit) {
        this.bi = bi;
        this.rabbit = rabbit;
    }

    static final int RETRY_DAYS = 3;

    @Scheduled(cron = "${foodsave.reactivation.cron:0 0 16 * * *}", zone = "Asia/Almaty")
    @Transactional(readOnly = true)
    public void run() {
        Instant now = Instant.now();
        int day7 = fire("DAY7_NO_REPEAT", now, 7);
        int day14 = fire("DAY14_NO_REPEAT", now, 14);
        int day30 = fire("DAY30_DORMANT", now, 30);
        log.info("reactivation triggers: day7={} day14={} day30={}", day7, day14, day30);
    }

    private int fire(String trigger, Instant now, int days) {
        return fire(trigger, now.minus(Duration.ofDays(days + RETRY_DAYS)), now.minus(Duration.ofDays(days)));
    }

    private int fire(String trigger, Instant windowStart, Instant windowEnd) {
        List<Object[]> rows = bi.customersLastOrderedBetween(windowStart, windowEnd);
        for (Object[] r : rows) {
            var event = new CustomerReactivationTriggerEvent(
                    r[0].toString(), trigger, ((Instant) r[1]).toString());
            rabbit.convertAndSend(RabbitExchanges.NOTIFICATION_EVENTS,
                    RabbitExchanges.Routing.CUSTOMER_REACTIVATION_TRIGGER,
                    FoodSaveEvent.of("CUSTOMER_REACTIVATION_TRIGGER", event));
        }
        return rows.size();
    }
}
