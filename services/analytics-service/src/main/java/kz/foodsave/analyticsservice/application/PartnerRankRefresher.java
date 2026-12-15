package kz.foodsave.analyticsservice.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Раз в 10 минут обновляет materialized view analytics.partner_rank_30d.
 * При 2+ репликах — нужен ShedLock (ставится в M3 hardening).
 */
@Component
@EnableScheduling
public class PartnerRankRefresher {

    private static final Logger log = LoggerFactory.getLogger(PartnerRankRefresher.class);

    private final AnalyticsService analytics;

    public PartnerRankRefresher(AnalyticsService analytics) {
        this.analytics = analytics;
    }

    @Scheduled(fixedDelay = 10 * 60 * 1000, initialDelay = 60 * 1000)
    public void refresh() {
        try {
            analytics.refreshPartnerRank();
            log.debug("partner_rank_30d refreshed");
        } catch (Exception e) {
            log.warn("partner_rank refresh failed: {}", e.getMessage());
        }
    }
}
