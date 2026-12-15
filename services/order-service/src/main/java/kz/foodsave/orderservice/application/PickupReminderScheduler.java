package kz.foodsave.orderservice.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Sends one reminder two hours before pickup and one 45 minutes before close. */
@Component
public class PickupReminderScheduler {

    private static final Logger log = LoggerFactory.getLogger(PickupReminderScheduler.class);
    private final OrderService orders;
    private final PlatformSettingsService settings;

    public PickupReminderScheduler(OrderService orders, PlatformSettingsService settings) {
        this.orders = orders;
        this.settings = settings;
    }

    @Scheduled(fixedDelayString = "${foodsave.order.pickup-reminder-interval-ms:300000}")
    public void run() {
        try {
            int pickup = orders.enqueuePickupStartReminders(Duration.ofHours(2));
            int close = orders.enqueuePickupCloseReminders(Duration.ofMinutes(45));
            // Заведению — порог из админки («Скоро выдача»).
            int partner = orders.enqueuePartnerPickupSoon(Duration.ofMinutes(settings.partnerPickupSoonMinutes()));
            if (pickup + close + partner > 0) {
                log.info("pickup reminders queued: two-hours={} closing-soon={} partner-soon={}", pickup, close, partner);
            }
        } catch (Exception e) {
            log.warn("pickup reminder sweep failed: {}", e.getMessage());
        }
    }
}
