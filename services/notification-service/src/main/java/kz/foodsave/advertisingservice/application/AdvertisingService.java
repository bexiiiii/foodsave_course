package kz.foodsave.advertisingservice.application;

import kz.foodsave.advertisingservice.domain.Campaign;
import kz.foodsave.advertisingservice.domain.Impression;
import kz.foodsave.advertisingservice.domain.Repos;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class AdvertisingService {

    private final Repos.CampaignRepo campaigns;
    private final Repos.ImpressionRepo impressions;
    private final FrequencyCap freq;

    public AdvertisingService(Repos.CampaignRepo campaigns,
                              Repos.ImpressionRepo impressions,
                              FrequencyCap freq) {
        this.campaigns = campaigns;
        this.impressions = impressions;
        this.freq = freq;
    }

    @Transactional(readOnly = true)
    public List<Campaign> activeBanners(String placement, String locale, UUID cityId, UUID userId) {
        List<Campaign> all = campaigns.findActive(Campaign.Type.BANNER, placement, locale, cityId, Instant.now());
        return filterByFrequencyAndBudget(all, userId);
    }

    @Transactional(readOnly = true)
    public List<Campaign> activeGeoPushes(double lat, double lng, UUID cityId, UUID userId) {
        List<Campaign> candidates = campaigns.findActive(Campaign.Type.GEO_PUSH, null, null, cityId, Instant.now());
        List<Campaign> result = new ArrayList<>();
        for (Campaign c : candidates) {
            if (c.getGeoLat() == null || c.getGeoLng() == null || c.getGeoRadiusMeters() == null) continue;
            double d = haversineMeters(lat, lng, c.getGeoLat().doubleValue(), c.getGeoLng().doubleValue());
            if (d <= c.getGeoRadiusMeters() && freq.tryShow(userId, c.getId(), c.getFrequencyCapPerWeek())) {
                result.add(c);
            }
        }
        result.sort(Comparator.comparingInt(Campaign::getWeight).reversed());
        return result;
    }

    /**
     * Засчитывает показ баннера.
     *
     * <p>Приложение перерисовывает главный экран каждые пару секунд и на каждой
     * перерисовке отмечает показ. Раньше каждая отметка писала строку, списывала
     * бюджет рекламодателя и приближала недельный лимит: семь перерисовок — и
     * баннер пропадал у человека на неделю, а кампания платила за то, что никто
     * не видел. Теперь повтор в течение получаса ничего из этого не делает.</p>
     *
     * @return показ или {@code null}, если это повтор уже засчитанного
     */
    public Impression trackImpression(UUID campaignId, UUID userId, String placement) {
        Campaign c = campaigns.findById(campaignId)
                .orElseThrow(() -> new NotFoundException("Campaign", campaignId.toString()));
        if (!freq.markNewView(userId, campaignId)) return null;
        Impression i = impressions.save(new Impression(campaignId, userId, placement));
        c.recordImpressionSpend();
        freq.recordShown(userId, campaignId);
        return i;
    }

    // ────────────────────────── admin ──────────────────────────

    public Campaign create(Campaign c) { return campaigns.save(c); }

    public Campaign activate(UUID id) {
        Campaign c = byId(id);
        c.activate();
        return c;
    }

    public Campaign pause(UUID id) {
        Campaign c = byId(id);
        c.pause();
        return c;
    }

    public Campaign byId(UUID id) {
        return campaigns.findById(id).orElseThrow(() -> new NotFoundException("Campaign", id.toString()));
    }

    public List<Campaign> all() {
        return campaigns.findAll();
    }

    /** @Scheduled triggers активации/завершения по start_at/end_at */
    public int reconcileSchedule() {
        Instant now = Instant.now();
        int touched = 0;
        for (Campaign c : campaigns.findScheduledOrActive()) {
            if (c.getStatus() == Campaign.Status.SCHEDULED && !c.getStartsAt().isAfter(now)) {
                c.activate(); touched++;
            } else if (c.getStatus() == Campaign.Status.ACTIVE && c.getEndsAt().isBefore(now)) {
                c.end(); touched++;
            }
        }
        return touched;
    }

    /** Аналитика баннера/кампании: показы + расход + бюджет (screen 77). */
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public BannerAnalytics analytics(UUID campaignId) {
        Campaign c = campaigns.findById(campaignId)
                .orElseThrow(() -> new kz.foodsave.shared.domain.exception.NotFoundException(
                        "Campaign", campaignId.toString()));
        long impr = impressions.countByCampaignId(campaignId);
        Long budget = c.getBudgetTotalCents();
        return new BannerAnalytics(campaignId, impr, c.getSpendCents(), budget == null ? 0L : budget);
    }

    public record BannerAnalytics(UUID campaignId, long impressions, long spendCents, long budgetCents) {}

    private List<Campaign> filterByFrequencyAndBudget(List<Campaign> all, UUID userId) {
        List<Campaign> ok = new ArrayList<>();
        for (Campaign c : all) {
            if (c.getBudgetTotalCents() != null && c.getSpendCents() >= c.getBudgetTotalCents()) continue;
            if (!freq.tryShow(userId, c.getId(), c.getFrequencyCapPerWeek())) continue;
            ok.add(c);
        }
        ok.sort(Comparator.comparingInt(Campaign::getWeight).reversed());
        return ok;
    }

    private static double haversineMeters(double lat1, double lng1, double lat2, double lng2) {
        double R = 6371000;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return R * c;
    }
}
