package kz.foodsave.analyticsservice.application;

import kz.foodsave.analyticsservice.domain.OrderFactRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Partner Activity Score — отдельная ось от {@link QualityScoreService}.
 * Quality Score говорит «хорошо ли заведение выполняет заказы», этот —
 * «сколько вообще продаёт и растёт или падает». CRM-команде нужны обе:
 * заведение может быть безупречным по качеству и при этом мёртвым по
 * объёму — с ним нужно работать по-другому, чем с тем, кто много
 * отменяет.
 */
@Service
public class PartnerActivityScoreService {

    /** Меньше заказов за период, чем это — уже не Scale/Grow, а Low activity. */
    private static final long LOW_ACTIVITY_THRESHOLD = 15;

    private final OrderFactRepository facts;

    public PartnerActivityScoreService(OrderFactRepository facts) {
        this.facts = facts;
    }

    public enum Tier {
        /** Сильные продажи, объём держится или растёт. */
        SCALE,
        /** Есть спрос, но объём падает — есть, над чем работать. */
        GROW,
        /** Продажи есть, но их мало. */
        LOW_ACTIVITY,
        /** Ни одного заказа за период. */
        DEAD
    }

    public record Score(UUID partnerId, long orders, long previousOrders, double growthPct, Tier tier) {}

    static Score compute(UUID partnerId, long orders, long previousOrders) {
        double growth = previousOrders == 0
                ? (orders > 0 ? 100.0 : 0.0)
                : (double) (orders - previousOrders) / previousOrders * 100.0;
        Tier tier;
        if (orders == 0) {
            tier = Tier.DEAD;
        } else if (orders < LOW_ACTIVITY_THRESHOLD) {
            tier = Tier.LOW_ACTIVITY;
        } else {
            tier = growth >= 0 ? Tier.SCALE : Tier.GROW;
        }
        return new Score(partnerId, orders, previousOrders, growth, tier);
    }

    @Transactional(readOnly = true)
    public Score forPartner(UUID partnerId, int days) {
        return forPartner(partnerId, AnalyticsWindow.lastDays(days));
    }

    /** Окно и окно той же длины непосредственно перед ним (рост к прошлому периоду). */
    @Transactional(readOnly = true)
    public Score forPartner(UUID partnerId, AnalyticsWindow w) {
        AnalyticsWindow prev = w.previous();
        long orders = facts.activeOrderCountBetween(partnerId, w.from(), w.to());
        long previous = facts.activeOrderCountBetween(partnerId, prev.from(), prev.to());
        return compute(partnerId, orders, previous);
    }

    @Transactional(readOnly = true)
    public List<Score> ranking(int days) {
        return ranking(AnalyticsWindow.lastDays(days));
    }

    /** Все партнёры разом — без N+1 запросов. Кто не продавал вообще, тоже попадает (DEAD). */
    @Transactional(readOnly = true)
    public List<Score> ranking(AnalyticsWindow w) {
        AnalyticsWindow prev = w.previous();
        Map<UUID, Long> current = toMap(facts.activeOrderCountsAllBetween(w.from(), w.to()));
        Map<UUID, Long> previous = toMap(facts.activeOrderCountsAllBetween(prev.from(), prev.to()));

        Map<UUID, Long> allPartners = new HashMap<>(current);
        previous.keySet().forEach(id -> allPartners.putIfAbsent(id, 0L));

        List<Score> out = new ArrayList<>(allPartners.size());
        for (UUID id : allPartners.keySet()) {
            out.add(compute(id, current.getOrDefault(id, 0L), previous.getOrDefault(id, 0L)));
        }
        out.sort((a, b) -> Long.compare(b.orders(), a.orders()));
        return out;
    }

    private static Map<UUID, Long> toMap(List<Object[]> rows) {
        Map<UUID, Long> m = new HashMap<>();
        for (Object[] r : rows) m.put((UUID) r[0], ((Number) r[1]).longValue());
        return m;
    }
}
