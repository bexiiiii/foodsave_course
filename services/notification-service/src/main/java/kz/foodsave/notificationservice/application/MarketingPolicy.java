package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.grpc.NeighbourClients;
import kz.foodsave.proto.user.UserPreferencesResponse;

import java.time.LocalTime;
import java.util.Map;
import java.util.Optional;

/**
 * Какие шаблоны — маркетинг покупателю, насколько каждый важен и к какой
 * настройке пользователя относится. Транзакционных пушей (заказ оплачен, собран,
 * выдан, отменён, напоминание о самовывозе) здесь нет: их лимиты не касаются.
 */
public final class MarketingPolicy {

    /**
     * Важность: чем меньше rank, тем важнее. Более важный пуш может уйти вскоре после
     * менее важного (см. {@link MarketingGuard}); наоборот — только через полный интервал.
     * Так подборка в 11:30 не пропадает из-за «возврата» в 10:00, а «день 0» в 19:00 —
     * из-за вечерней подборки в 18:00.
     */
    public enum Priority {
        /** Ответ на действие самого человека: корзина, любимое заведение, отзыв, повтор заказа. */
        TRIGGER(1),
        /** Разовое и ручное: «день 0» после регистрации, рассылка из админки, автоматизация. */
        ONBOARDING(2),
        /** Ежедневная подборка: обед, вечер, привычный час. */
        DIGEST(3),
        /** Возврат на 7 / 14 / 30 день. */
        REACTIVATION(4);

        private final int rank;

        Priority(int rank) { this.rank = rank; }

        public int rank() { return rank; }

        public boolean higherThan(Priority other) { return rank < other.rank; }

        static Priority ofRank(int rank) {
            for (Priority p : values()) if (p.rank == rank) return p;
            return REACTIVATION;
        }
    }

    /** Настройка пользователя, которой подчиняется пуш. */
    public enum Category {
        /** «Избранное»: любимое заведение выставило боксы. */
        FAVORITES,
        /** «Рядом»: подборка боксов поблизости (geoPush). */
        NEARBY,
        /** «Акции»: возврат, напоминания, рассылки. */
        PROMO
    }

    public record Rule(Priority priority, Category category) {}

    private static final Map<String, Rule> RULES = Map.ofEntries(
            Map.entry("CART_REMINDER", new Rule(Priority.TRIGGER, Category.PROMO)),
            Map.entry("FAVORITE_PARTNER_RESTOCKED", new Rule(Priority.TRIGGER, Category.FAVORITES)),
            Map.entry("REVIEW_REQUEST", new Rule(Priority.TRIGGER, Category.PROMO)),
            Map.entry("REORDER_SUGGESTION", new Rule(Priority.TRIGGER, Category.PROMO)),
            Map.entry("DAY0_NO_PURCHASE", new Rule(Priority.ONBOARDING, Category.PROMO)),
            Map.entry("PEAK_DIGEST_LUNCH", new Rule(Priority.DIGEST, Category.NEARBY)),
            Map.entry("PEAK_DIGEST_EVENING", new Rule(Priority.DIGEST, Category.NEARBY)),
            Map.entry("PEAK_DIGEST_HABIT", new Rule(Priority.DIGEST, Category.NEARBY)),
            Map.entry("NEW_BOX_NEARBY", new Rule(Priority.DIGEST, Category.NEARBY)),
            Map.entry("NEW_BOX_LUNCH_A", new Rule(Priority.DIGEST, Category.NEARBY)),
            Map.entry("NEW_BOX_LUNCH_B", new Rule(Priority.DIGEST, Category.NEARBY)),
            Map.entry("NEW_BOX_LUNCH_C", new Rule(Priority.DIGEST, Category.NEARBY)),
            Map.entry("NEW_BOX_EVENING_A", new Rule(Priority.DIGEST, Category.NEARBY)),
            Map.entry("NEW_BOX_EVENING_B", new Rule(Priority.DIGEST, Category.NEARBY)),
            Map.entry("NEW_BOX_EVENING_C", new Rule(Priority.DIGEST, Category.NEARBY)),
            Map.entry("DAY7_NO_REPEAT", new Rule(Priority.REACTIVATION, Category.PROMO)),
            Map.entry("DAY14_NO_REPEAT", new Rule(Priority.REACTIVATION, Category.PROMO)),
            Map.entry("DAY30_DORMANT", new Rule(Priority.REACTIVATION, Category.PROMO)));

    private MarketingPolicy() {}

    public static boolean isMarketing(String templateId) {
        return templateId != null && RULES.containsKey(templateId);
    }

    public static Priority priority(String templateId) {
        Rule r = templateId == null ? null : RULES.get(templateId);
        return r == null ? Priority.REACTIVATION : r.priority();
    }

    public static Category category(String templateId) {
        Rule r = templateId == null ? null : RULES.get(templateId);
        return r == null ? Category.PROMO : r.category();
    }

    /**
     * Можно ли слать человеку маркетинговый пуш этого типа: пуши не выключены, тип
     * включён, сейчас не его тихие часы. Отдельного согласия на рекламу не требуется.
     *
     * @param unknown что отвечать, если настройки узнать не удалось
     */
    public static boolean allowed(Optional<UserPreferencesResponse> prefs, Category category, LocalTime now,
                                  boolean unknown) {
        return prefs.map(p -> allowed(p, category, now)).orElse(unknown);
    }

    public static boolean allowed(UserPreferencesResponse p, Category category, LocalTime now) {
        if (!p.getPush() || NeighbourClients.inQuietHours(p, now)) return false;
        return switch (category) {
            case NEARBY -> p.getGeoPush();
            // Старый user-service типов не знает (type_settings = false) — считаем включёнными.
            case FAVORITES -> !p.getTypeSettings() || p.getFavoritesPush();
            case PROMO -> !p.getTypeSettings() || p.getPromoPush();
        };
    }
}
