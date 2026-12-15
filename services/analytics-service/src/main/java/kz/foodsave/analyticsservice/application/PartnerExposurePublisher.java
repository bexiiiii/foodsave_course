package kz.foodsave.analyticsservice.application;

import kz.foodsave.shared.domain.event.partner.PartnerExposureChangedEvent;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Publishes the full policy snapshot so consumers can recover after restart. */
@Component
public class PartnerExposurePublisher {
    private final QualityScoreService quality;
    private final EventPublisher events;

    public PartnerExposurePublisher(QualityScoreService quality, EventPublisher events) {
        this.quality = quality;
        this.events = events;
    }

    @Scheduled(cron = "${foodsave.partner-exposure.cron:0 15 */6 * * *}", zone = "Asia/Almaty")
    public void publishSnapshot() {
        for (var policy : quality.exposurePolicies()) {
            events.publish(RabbitExchanges.ADMIN_EVENTS, RabbitExchanges.Routing.PARTNER_EXPOSURE_CHANGED,
                    new PartnerExposureChangedEvent(policy.partnerId().toString(), policy.restrictExposure()),
                    "PARTNER_EXPOSURE_CHANGED");
        }
    }
}
