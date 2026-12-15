package kz.foodsave.userservice.application;

import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.event.customer.CustomerReactivationTriggerEvent;
import kz.foodsave.shared.messaging.RabbitExchanges;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Зарегистрировался и не купил. Раз в сутки, окно [72ч, 24ч) назад: человек
 * попадает в выборку два дня подряд, а notification-service шлёт пуш один раз —
 * если в первый день его срезал лимит частоты, на второй он всё-таки уйдёт.
 * Раньше окно было двухчасовым [26ч, 24ч), и пуш получали только те, кто
 * зарегистрировался между 17:00 и 19:00. Локально — hasOrdered обновляет
 * {@link kz.foodsave.userservice.messaging.EventListeners} по событию
 * order.created, поэтому здесь не нужен поход в order-service.
 *
 * <p>В событии — Keycloak-id: на него записаны устройства и входящие в
 * notification-service. С внутренним users.id пуш не находил телефон.</p>
 */
@Component
@EnableScheduling
public class Day0TriggerJob {

    private static final Logger log = LoggerFactory.getLogger(Day0TriggerJob.class);

    private final UserAccountRepository users;
    private final RabbitTemplate rabbit;

    static final Duration WINDOW_FROM = Duration.ofHours(72);
    static final Duration WINDOW_TO = Duration.ofHours(24);

    /** Событие для notification-service: получатель — Keycloak-id покупателя. */
    static CustomerReactivationTriggerEvent event(UserAccount u) {
        return new CustomerReactivationTriggerEvent(u.getKeycloakId().toString(), "DAY0_NO_PURCHASE", null);
    }

    public Day0TriggerJob(UserAccountRepository users, RabbitTemplate rabbit) {
        this.users = users;
        this.rabbit = rabbit;
    }

    @Scheduled(cron = "${foodsave.day0-trigger.cron:0 0 19 * * *}", zone = "Asia/Almaty")
    @Transactional(readOnly = true)
    public void run() {
        Instant now = Instant.now();
        List<UserAccount> candidates = users.findByHasOrderedFalseAndCreatedAtBetween(
                now.minus(WINDOW_FROM), now.minus(WINDOW_TO));
        int sent = 0;
        for (UserAccount u : candidates) {
            if (u.isBlocked() || u.getDeletedAt() != null) continue;
            rabbit.convertAndSend(RabbitExchanges.NOTIFICATION_EVENTS,
                    RabbitExchanges.Routing.CUSTOMER_REACTIVATION_TRIGGER,
                    FoodSaveEvent.of("CUSTOMER_REACTIVATION_TRIGGER", event(u)));
            sent++;
        }
        log.info("day-0 triggers: {} (candidates {})", sent, candidates.size());
    }
}
