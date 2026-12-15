package kz.foodsave.advertisingservice.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
public class CampaignScheduler {

    private static final Logger log = LoggerFactory.getLogger(CampaignScheduler.class);

    private final AdvertisingService ads;

    public CampaignScheduler(AdvertisingService ads) {
        this.ads = ads;
    }

    /**
     * Каждую минуту: активируем кампании по start_at, завершаем по end_at.
     * При 2+ репликах требуется ShedLock — добавится в M3 hardening (см. settings.gradle).
     */
    @Scheduled(fixedDelay = 60_000)
    public void reconcileSchedule() {
        try {
            int touched = ads.reconcileSchedule();
            if (touched > 0) log.info("campaigns reconciled: {} status changes", touched);
        } catch (Exception e) {
            log.warn("reconcile failed: {}", e.getMessage());
        }
    }
}
