package kz.foodsave.loyaltyservice.application;

import kz.foodsave.loyaltyservice.domain.BonusRules;
import kz.foodsave.loyaltyservice.domain.Promocode;
import kz.foodsave.loyaltyservice.domain.ReferralCampaign;
import kz.foodsave.loyaltyservice.domain.Repos;
import kz.foodsave.loyaltyservice.domain.ScoreEvent;
import kz.foodsave.loyaltyservice.domain.UserAchievement;
import kz.foodsave.loyaltyservice.domain.UserScore;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.UUID;

@Service
@Transactional
public class LoyaltyService {

    /** 1 кг (1000 г) спасённой еды = 10 очков */
    private static final BigDecimal POINTS_PER_GRAM = new BigDecimal("0.01");
    private static final ZoneId FOOD_SAVE_ZONE = ZoneId.of("Asia/Almaty");

    private static final String REF_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    private final Repos.UserScoreRepo scores;
    private final Repos.ScoreEventRepo events;
    private final Repos.PromocodeRepo promos;
    private final Repos.BonusRulesRepo bonusRules;
    private final Repos.ReferralCampaignRepo campaigns;
    private final Repos.UserAchievementRepo achievements;
    private final kz.foodsave.loyaltyservice.grpc.UserNames names;
    private final SecureRandom rnd = new SecureRandom();

    public LoyaltyService(Repos.UserScoreRepo scores,
                          Repos.ScoreEventRepo events,
                          Repos.PromocodeRepo promos,
                          Repos.BonusRulesRepo bonusRules,
                          Repos.ReferralCampaignRepo campaigns,
                          Repos.UserAchievementRepo achievements,
                          kz.foodsave.loyaltyservice.grpc.UserNames names) {
        this.names = names;
        this.scores = scores;
        this.events = events;
        this.promos = promos;
        this.bonusRules = bonusRules;
        this.campaigns = campaigns;
        this.achievements = achievements;
    }

    /** Идемпотентное начисление за один заказ — повтор того же orderId не даст эффекта (UNIQUE). */
    public UserScore awardForOrderCompleted(UUID userId, UUID orderId, long foodWeightGrams) {
        UserScore s = scores.findById(userId).orElseGet(() -> initScore(userId));
        // Повторная доставка order.completed — уже учтено. Раньше дубль ловился только по
        // UNIQUE при коммите (save без flush), уже после catch: транзакция откатывалась,
        // сообщение возвращалось в очередь и падало снова.
        if (events.existsByOrderIdAndReason(orderId, ScoreEvent.REASON_ORDER_COMPLETED)) return s;
        int delta = BigDecimal.valueOf(foodWeightGrams)
                .multiply(POINTS_PER_GRAM)
                .setScale(0, RoundingMode.HALF_UP)
                .intValueExact();
        try {
            events.saveAndFlush(new ScoreEvent(userId, orderId, delta, ScoreEvent.REASON_ORDER_COMPLETED));
        } catch (org.springframework.dao.DataIntegrityViolationException dup) {
            // тот же order_id уже учтён — no-op (идемпотентность)
            return s;
        }
        s.addCompletedOrder(delta, foodWeightGrams);
        // Первый завершённый заказ: бонус за первый заказ и реферальные бонусы.
        // Считаем по событиям, как и completedOrderCount: только что записанное уже учтено.
        if (events.countByUserIdAndReason(userId, ScoreEvent.REASON_ORDER_COMPLETED) == 1) {
            grantFirstOrderBonuses(s, orderId);
        }
        scores.save(s);
        checkAndAwardMilestones(userId);
        return s;
    }

    /**
     * Бонусы за первый завершённый заказ — по текущим BonusRules и живой реферальной кампании.
     * Каждый бонус пишется с order_id заказа: UNIQUE(order_id, reason) не даст начислить дважды.
     */
    private void grantFirstOrderBonuses(UserScore invitee, UUID orderId) {
        EffectiveBonusRules r = effectiveRules();
        if (r.firstOrderBonus() > 0
                && !events.existsByOrderIdAndReason(orderId, ScoreEvent.REASON_FIRST_ORDER)) {
            events.save(new ScoreEvent(invitee.getUserId(), orderId, r.firstOrderBonus(),
                    ScoreEvent.REASON_FIRST_ORDER));
            invitee.addPoints(r.firstOrderBonus(), 0);
        }

        UUID inviterId = invitee.getReferredBy();
        if (inviterId == null || inviterId.equals(invitee.getUserId())) return;
        ReferralBonus bonus = referralBonusNow(Instant.now());
        String note = bonus.campaignId() == null ? "bonus_rules" : "campaign:" + bonus.campaignId();
        if (bonus.inviteeBonus() > 0
                && !events.existsByOrderIdAndReason(orderId, ScoreEvent.REASON_REFERRAL_INVITEE)) {
            events.save(new ScoreEvent(invitee.getUserId(), orderId, bonus.inviteeBonus(),
                    ScoreEvent.REASON_REFERRAL_INVITEE, null, note));
            invitee.addPoints(bonus.inviteeBonus(), 0);
        }
        if (bonus.inviterBonus() > 0
                && !events.existsByOrderIdAndReason(orderId, ScoreEvent.REASON_REFERRAL)) {
            UserScore inviter = scores.findById(inviterId).orElseGet(() -> initScore(inviterId));
            events.save(new ScoreEvent(inviterId, orderId, bonus.inviterBonus(),
                    ScoreEvent.REASON_REFERRAL, null, note));
            inviter.addPoints(bonus.inviterBonus(), 0);
            scores.save(inviter);
        }
    }

    /** Реферальные бонусы: campaignId = null — значения из BonusRules. */
    public record ReferralBonus(int inviterBonus, int inviteeBonus, UUID campaignId) {}

    /**
     * Бонусы из живой кампании (isLiveNow). Если живых несколько — берём начавшуюся
     * последней, при равенстве — созданную последней, затем по id: выбор детерминирован.
     * Нет живой кампании — значения из BonusRules.
     */
    @Transactional(readOnly = true)
    public ReferralBonus referralBonusNow(Instant now) {
        return campaigns.findByActiveTrue().stream()
                .filter(c -> c.isLiveNow(now))
                .max(java.util.Comparator.comparing(ReferralCampaign::getStartsAt)
                        .thenComparing(ReferralCampaign::getCreatedAt,
                                java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder()))
                        .thenComparing(ReferralCampaign::getId))
                .map(c -> new ReferralBonus(c.getInviterBonus(), c.getInviteeBonus(), c.getId()))
                .orElseGet(() -> {
                    EffectiveBonusRules r = effectiveRules();
                    return new ReferralBonus(r.referralInviterBonus(), r.referralInviteeBonus(), null);
                });
    }

    // ───────────────────── achievements ─────────────────────

    private static final String[][] ORDER_MILESTONES = {
            {"1", "FIRST_BOX"}, {"10", "TEN_BOXES"}, {"50", "FOOD_SAVER"},
            {"100", "ECO_HERO"}, {"250", "FOODSAVE_LEGEND"}
    };

    /** Идемпотентно (PK user+achievement) выдаёт ачивки по числу выполненных заказов. */
    public void checkAndAwardMilestones(UUID userId) {
        long orderCount = events.countByUserIdAndReason(userId, ScoreEvent.REASON_ORDER_COMPLETED);
        for (String[] m : ORDER_MILESTONES) {
            if (orderCount >= Long.parseLong(m[0])) {
                awardAchievement(userId, m[1]);
            }
        }
    }

    public boolean awardAchievement(UUID userId, String achievementId) {
        if (achievements.existsById(new UserAchievement.Key(userId, achievementId))) return false;
        try {
            achievements.save(new UserAchievement(userId, achievementId));
            return true;
        } catch (org.springframework.dao.DataIntegrityViolationException dup) {
            return false;
        }
    }

    @Transactional(readOnly = true)
    public java.util.List<UserAchievement> achievementsOf(UUID userId) {
        return achievements.findByUserId(userId);
    }

    // ───────────────────── bonus rules (screen 63) ─────────────────────

    @Transactional(readOnly = true)
    public BonusRules rules() {
        return bonusRules.findById((short) 1)
                .orElseThrow(() -> new NotFoundException("BonusRules", "1"));
    }

    public BonusRules updateRules(BigDecimal pointToKzt, BigDecimal cashbackPercent, BigDecimal maxPayPercent,
                                  int expiryDays, int firstOrderBonus, int referralInviterBonus,
                                  int referralInviteeBonus, UUID by) {
        BonusRules r = rules();
        r.update(pointToKzt, cashbackPercent, maxPayPercent, expiryDays, firstOrderBonus,
                referralInviterBonus, referralInviteeBonus, by);
        invalidateRulesCache();
        return r;
    }

    /** Сколько живёт снимок правил в памяти: начисления читают его на каждом событии. */
    static final long RULES_TTL_MILLIS = 30_000;

    private record CachedRules(EffectiveBonusRules rules, long loadedAtMillis) {}

    private volatile CachedRules cachedRules;

    /**
     * Действующие правила бонусной программы. Кэш на {@link #RULES_TTL_MILLIS};
     * сохранение правил сбрасывает его сразу и ещё раз после коммита. Строки нет —
     * значения по умолчанию (как засеяно миграцией), начисления не падают.
     */
    public EffectiveBonusRules effectiveRules() {
        CachedRules c = cachedRules;
        long now = System.currentTimeMillis();
        if (c != null && now - c.loadedAtMillis() < RULES_TTL_MILLIS) return c.rules();
        EffectiveBonusRules fresh = EffectiveBonusRules.of(bonusRules.findById((short) 1).orElse(null));
        cachedRules = new CachedRules(fresh, now);
        return fresh;
    }

    private void invalidateRulesCache() {
        cachedRules = null;
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() { cachedRules = null; }
                    });
        }
    }

    // ───────────────────── ручная корректировка (screen 64) ─────────────────────

    /** Начисление (delta>0) / списание (delta<0) бонусов вручную админом. */
    public UserScore adjust(UUID userId, int delta, String reason) {
        return adjust(userId, delta, reason, null);
    }

    /** @param adminId кто провёл корректировку — пишется в score_events.created_by. */
    public UserScore adjust(UUID userId, int delta, String reason, UUID adminId) {
        UserScore s = scores.findById(userId).orElseGet(() -> initScore(userId));
        int applied = delta;
        if (delta < 0 && s.getPoints() + delta < 0) {
            applied = (int) -s.getPoints();   // не уводим баланс в минус
        }
        String tag = ScoreEvent.REASON_ADJUSTMENT + (reason == null ? "" : ":" + reason);
        if (tag.length() > 64) tag = tag.substring(0, 64);
        events.save(new ScoreEvent(userId, null, applied, tag, adminId, reason));
        s.addPoints(applied, 0);
        return scores.save(s);
    }

    /** Журнал ручных корректировок, свежие сверху. userId = null — по всем пользователям. */
    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<ScoreEvent> adjustments(
            UUID userId, org.springframework.data.domain.Pageable pageable) {
        return userId == null
                ? events.findByReasonStartingWithOrderByCreatedAtDesc(ScoreEvent.REASON_ADJUSTMENT, pageable)
                : events.findByUserIdAndReasonStartingWithOrderByCreatedAtDesc(
                        userId, ScoreEvent.REASON_ADJUSTMENT, pageable);
    }

    public record Balance(UUID userId, long points, BigDecimal valueKzt, BigDecimal pointToKzt,
                          String level, int ordersCompleted, String referralCode,
                          UUID referredBy, Instant updatedAt) {}

    /** Баланс для админки. Строку очков не создаёт: нет строки — нулевой баланс. */
    @Transactional(readOnly = true)
    public Balance balanceOf(UUID userId) {
        EffectiveBonusRules r = effectiveRules();
        int orders = completedOrderCount(userId);
        String level = levelInfo(orders).level();
        return scores.findById(userId)
                .map(s -> new Balance(userId, s.getPoints(), r.pointsToKzt(s.getPoints()), r.pointToKzt(),
                        level, orders, s.getReferralCode(), s.getReferredBy(), s.getUpdatedAt()))
                .orElseGet(() -> new Balance(userId, 0, r.pointsToKzt(0), r.pointToKzt(),
                        level, orders, null, null, null));
    }

    @Transactional(readOnly = true)
    public java.util.List<ScoreEvent> history(UUID userId) {
        return events.findByUserIdOrderByCreatedAtDesc(userId);
    }

    /** Возврат бонусов при refund (cashback% от возвращённой суммы). Вызывается листенером. */
    public void creditRefundBonus(UUID userId, UUID orderId, long refundedAmountCents) {
        // Бонус за возврат — один раз на заказ (UNIQUE order_id+reason): повторная доставка
        // refund.approved раньше начисляла его снова.
        if (orderId != null && events.existsByOrderIdAndReason(orderId, ScoreEvent.REASON_BONUS_REFUND)) return;
        // cashback% и курс бонуса — из действующих BonusRules.
        int bonus = effectiveRules().cashbackPoints(refundedAmountCents);
        if (bonus <= 0) return;
        UserScore s = scores.findById(userId).orElseGet(() -> initScore(userId));
        events.saveAndFlush(new ScoreEvent(userId, orderId, bonus, ScoreEvent.REASON_BONUS_REFUND));
        s.addPoints(bonus, 0);
        scores.save(s);
    }

    // ───────────────────── impact / leaderboard (mobile screen 36) ─────────────────────

    /** ~2.5 кг CO2 экономится на 1 кг спасённой еды. */
    private static final double CO2_PER_KG = 2.5;

    public record Impact(long foodSavedGrams, double co2Kg, int ordersCompleted, long rank) {}

    /**
     * Consecutive calendar weeks with at least one completed order. A streak
     * starts only after a completed pickup in the current week, so the app
     * never presents an old run as an active achievement.
     */
    public record Streak(int consecutiveWeeks, boolean activeThisWeek) {}

    @Transactional(readOnly = true)
    public Streak streakOf(UUID userId) {
        LocalDate currentWeek = weekStart(Instant.now());
        java.util.Set<LocalDate> completedWeeks = events.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .filter(event -> ScoreEvent.REASON_ORDER_COMPLETED.equals(event.getReason()))
                .map(event -> weekStart(event.getCreatedAt()))
                .collect(java.util.stream.Collectors.toSet());
        if (!completedWeeks.contains(currentWeek)) return new Streak(0, false);

        int weeks = 0;
        LocalDate cursor = currentWeek;
        while (completedWeeks.contains(cursor)) {
            weeks++;
            cursor = cursor.minusWeeks(1);
        }
        return new Streak(weeks, true);
    }

    private static LocalDate weekStart(Instant value) {
        return value.atZone(FOOD_SAVE_ZONE).toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    @Transactional(readOnly = true)
    public Impact impactOf(UUID userId) {
        UserScore s = scores.findById(userId).orElseGet(() -> new UserScore(userId, "TMP00000"));
        double co2 = s.getFoodSavedGrams() / 1000.0 * CO2_PER_KG;
        long rank = scores.countByFoodSavedGramsGreaterThan(s.getFoodSavedGrams()) + 1;
        return new Impact(s.getFoodSavedGrams(), co2, completedOrderCount(userId), rank);
    }

    /**
     * Строка рейтинга. displayName и avatarUrl — из user-service: раньше
     * приходил только userId, и приложение рисовало вместо людей uuid.
     */
    public record LeaderRow(UUID userId, long foodSavedGrams, double co2Kg, long points,
                            int rank, String displayName, String avatarUrl,
                            String level, String levelTitle, boolean isMe,
                            /** «18,6 кг» — готовая строка для экрана. */
                            String foodSavedText) {}

    @Transactional(readOnly = true)
    public java.util.List<LeaderRow> leaderboard(UUID me) {
        var top = scores.findTop20ByOrderByFoodSavedGramsDesc().stream()
                // Нулевые строки рейтинг не украшают — это те, кто ещё ничего не спас.
                .filter(s -> s.getFoodSavedGrams() > 0 || s.getUserId().equals(me))
                .toList();
        var people = names.of(top.stream().map(UserScore::getUserId).toList());
        java.util.List<LeaderRow> out = new java.util.ArrayList<>(top.size());
        int rank = 0;
        long prev = -1;
        for (int i = 0; i < top.size(); i++) {
            UserScore s = top.get(i);
            // Одинаковый результат — одинаковое место.
            if (s.getFoodSavedGrams() != prev) rank = i + 1;
            prev = s.getFoodSavedGrams();
            var person = people.get(s.getUserId());
            String name = person != null && person.displayName() != null ? person.displayName()
                    : "Спасатель еды #" + rank;
            int completedOrders = completedOrderCount(s.getUserId());
            String level = levelInfo(completedOrders).level();
            out.add(new LeaderRow(s.getUserId(), s.getFoodSavedGrams(),
                    s.getFoodSavedGrams() / 1000.0 * CO2_PER_KG, s.getPoints(),
                    rank, name, person == null ? null : person.avatarUrl(),
                    level, levelTitle(level), s.getUserId().equals(me),
                    kg(s.getFoodSavedGrams())));
        }
        return out;
    }

    public java.util.List<LeaderRow> leaderboard() {
        return leaderboard(null);
    }

    // ───────────────────── уровни ─────────────────────

    /** Пороги завершённых заказов и названия уровней. */
    private static final Object[][] LEVELS = {
            {"NEWCOMER", 0L, "Новичок"},
            {"FOOD_SAVER", 50L, "Хранитель еды"},
            {"ECO_HERO", 100L, "Эко-герой"},
            {"FOODSAVE_LEGEND", 250L, "Легенда FoodSave"},
    };

    public static String levelTitle(String code) {
        for (Object[] l : LEVELS) if (l[0].equals(code)) return (String) l[2];
        return code;
    }

    public record LevelInfo(String level, String levelTitle, String nextLevel, String nextLevelTitle,
                            Long pointsToNextLevel, int progressPercent) {}

    public static LevelInfo levelInfo(int completedOrders) {
        for (int i = LEVELS.length - 1; i >= 0; i--) {
            long from = (Long) LEVELS[i][1];
            if (completedOrders >= from) {
                if (i == LEVELS.length - 1) {
                    return new LevelInfo((String) LEVELS[i][0], (String) LEVELS[i][2], null, null, null, 100);
                }
                long to = (Long) LEVELS[i + 1][1];
                int progress = (int) Math.min(100, (completedOrders - from) * 100 / Math.max(1, to - from));
                return new LevelInfo((String) LEVELS[i][0], (String) LEVELS[i][2],
                        (String) LEVELS[i + 1][0], (String) LEVELS[i + 1][2], to - completedOrders, progress);
            }
        }
        return new LevelInfo("NEWCOMER", "Новичок", "FOOD_SAVER", "Хранитель еды", 50L, 0);
    }

    @Transactional(readOnly = true)
    public int completedOrderCount(UUID userId) {
        return Math.toIntExact(events.countByUserIdAndReason(userId, ScoreEvent.REASON_ORDER_COMPLETED));
    }

    static String kg(long grams) {
        if (grams < 1000) return grams + " г";
        return java.math.BigDecimal.valueOf(grams / 1000.0).setScale(1, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString().replace('.', ',') + " кг";
    }

    // ───────────────────── каталог ачивок ─────────────────────

    public record AchievementView(String id, String title, String description, String icon,
                                  int target, int progress, boolean earned, Instant earnedAt) {}

    /** Все ачивки с прогрессом — экран показывает и полученные, и следующие цели. */
    @Transactional(readOnly = true)
    public java.util.List<AchievementView> achievementCatalog(UUID userId) {
        var earned = new java.util.HashMap<String, Instant>();
        achievements.findByUserId(userId).forEach(a -> earned.put(a.getAchievementId(), a.getAwardedAt()));
        int orders = completedOrderCount(userId);
        java.util.List<AchievementView> out = new java.util.ArrayList<>();
        for (String[] m : ACHIEVEMENTS) {
            int target = Integer.parseInt(m[4]);
            Instant at = earned.get(m[0]);
            boolean creator = "FOODSAVE_CREATOR".equals(m[0]);
            int progress = creator ? (at == null ? 0 : target) : Math.min(orders, target);
            out.add(new AchievementView(m[0], m[1], m[2], m[3], target, progress,
                    at != null || (!creator && orders >= target), at));
        }
        return out;
    }

    /** id, название, описание, иконка (эмодзи), сколько заказов нужно. */
    private static final String[][] ACHIEVEMENTS = {
            {"FIRST_BOX", "Первый бокс", "Забрали первый заказ", "🥐", "1"},
            {"TEN_BOXES", "10 боксов", "Спасли 10 боксов от выброса", "🧺", "10"},
            {"FOOD_SAVER", "Хранитель еды", "50 заказов — это уже привычка", "🌱", "50"},
            {"ECO_HERO", "Эко-герой", "100 спасённых боксов", "🌍", "100"},
            {"FOODSAVE_LEGEND", "Легенда FoodSave", "250 спасённых боксов", "⭐", "250"},
            {"FOODSAVE_CREATOR", "Создатель находок", "Находка опубликована FoodSave", "🎬", "1"},
    };

    // ───────────────────── referral campaigns ─────────────────────

    public ReferralCampaign createCampaign(ReferralCampaign c) {
        return campaigns.save(c);
    }

    @Transactional(readOnly = true)
    public java.util.List<ReferralCampaign> listCampaigns() {
        return campaigns.findAll();
    }

    public ReferralCampaign toggleCampaign(UUID id, boolean active) {
        ReferralCampaign c = campaigns.findById(id)
                .orElseThrow(() -> new NotFoundException("ReferralCampaign", id.toString()));
        c.setActive(active);
        return c;
    }

    public record TopReferrer(UUID userId, long invited, long converted) {}

    public record ReferralStats(int days, long invited, long registered, long firstOrder,
                                long bonusesGranted, java.util.List<TopReferrer> topReferrers) {}

    /**
     * Статистика рефералки за последние {@code days} дней по user_scores.referred_by.
     * Отправленные приглашения не хранятся, поэтому invited = registered — число
     * зарегистрировавшихся по коду. firstOrder — из них с завершённым заказом;
     * bonusesGranted — сумма реферальных бонусов (обеим сторонам), начисленных в окне.
     */
    @Transactional(readOnly = true)
    public ReferralStats referralStats(int days) {
        int window = Math.max(1, Math.min(days, 3650));
        Instant since = Instant.now().minus(java.time.Duration.ofDays(window));
        Object[] totals = (Object[]) em.createNativeQuery("""
                        SELECT count(*), count(*) FILTER (WHERE orders_completed > 0)
                        FROM loyalty.user_scores
                        WHERE referred_by IS NOT NULL AND created_at >= :since
                        """)
                .setParameter("since", since).getSingleResult();
        long registered = ((Number) totals[0]).longValue();
        long firstOrder = ((Number) totals[1]).longValue();
        Number granted = (Number) em.createNativeQuery("""
                        SELECT coalesce(sum(delta_points), 0) FROM loyalty.score_events
                        WHERE reason IN (:r1, :r2) AND created_at >= :since
                        """)
                .setParameter("r1", ScoreEvent.REASON_REFERRAL)
                .setParameter("r2", ScoreEvent.REASON_REFERRAL_INVITEE)
                .setParameter("since", since).getSingleResult();
        @SuppressWarnings("unchecked")
        java.util.List<Object[]> rows = em.createNativeQuery("""
                        SELECT referred_by, count(*) AS invited,
                               count(*) FILTER (WHERE orders_completed > 0) AS converted
                        FROM loyalty.user_scores
                        WHERE referred_by IS NOT NULL AND created_at >= :since
                        GROUP BY referred_by
                        ORDER BY invited DESC, converted DESC, referred_by
                        LIMIT 10
                        """)
                .setParameter("since", since).getResultList();
        var top = rows.stream()
                .map(row -> new TopReferrer(toUuid(row[0]),
                        ((Number) row[1]).longValue(), ((Number) row[2]).longValue()))
                .toList();
        return new ReferralStats(window, registered, registered, firstOrder,
                granted == null ? 0 : granted.longValue(), top);
    }

    private static UUID toUuid(Object o) {
        return o instanceof UUID u ? u : UUID.fromString(o.toString());
    }

    /** Приглашённые этим пользователем, свежие сверху. */
    @Transactional(readOnly = true)
    public java.util.List<UserScore> inviteesOf(UUID userId) {
        return scores.findByReferredByOrderByCreatedAtDesc(userId);
    }

    /**
     * Строка очков заводится лениво, при первом обращении.
     *
     * <p>Метод был {@code readOnly}, и вставка до базы не доходила: Hibernate
     * в read-only транзакции не сбрасывает изменения. Наружу это выглядело так,
     * что реферальный код у пользователя менялся на каждый запрос —
     * поделиться им было невозможно.</p>
     */
    @Transactional
    public UserScore scoreOf(UUID userId) {
        return scores.findById(userId).orElseGet(() -> {
            scores.insertIfAbsent(userId, generateReferralCode());
            return scores.findById(userId)
                    .orElseThrow(() -> new IllegalStateException("Score row vanished: " + userId));
        });
    }

    public UserScore registerReferral(UUID newUserId, String referralCode) {
        if (scores.findById(newUserId).isPresent()) {
            throw new ConflictException("User already has a score");
        }
        UserScore inviter = scores.findByReferralCode(referralCode)
                .orElseThrow(() -> new NotFoundException("Referrer", referralCode));
        UserScore newScore = initScore(newUserId);
        newScore.setReferredBy(inviter.getUserId());
        return scores.save(newScore);
    }

    public UserScore initScore(UUID userId) {
        return scores.save(new UserScore(userId, generateReferralCode()));
    }

    private String generateReferralCode() {
        for (int i = 0; i < 10; i++) {
            StringBuilder sb = new StringBuilder(8);
            for (int k = 0; k < 8; k++) sb.append(REF_ALPHABET.charAt(rnd.nextInt(REF_ALPHABET.length())));
            String c = sb.toString();
            if (scores.findByReferralCode(c).isEmpty()) return c;
        }
        throw new IllegalStateException("Cannot generate unique referral code");
    }

    // ────────────────────────── promocodes ──────────────────────────

    public Promocode createPromocode(Promocode p) {
        if (promos.findByCode(p.getCode()).isPresent()) {
            throw new ConflictException("Promocode already exists");
        }
        return promos.save(p);
    }

    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<Promocode> listPromocodes(
            org.springframework.data.domain.Pageable pageable) {
        return promos.findAll(pageable);
    }

    public Promocode togglePromocode(UUID promoId, boolean active) {
        Promocode p = promos.findById(promoId).orElseThrow(() -> new NotFoundException("Promocode", promoId.toString()));
        p.setActive(active);
        return p;
    }

    @Transactional(readOnly = true)
    public ApplyResult validatePromo(String code, long orderAmountCents) {
        return validatePromo(code, orderAmountCents, null);
    }

    /**
     * Проверка промокода. Ошибка — с кодом и человеческим текстом: раньше
     * приходило «Promocode not active», и приложение не могло объяснить,
     * истёк код, закончился или просто не подходит к этому заведению.
     *
     * @param partnerId заведение из корзины; null — не проверяем привязку
     */
    @Transactional(readOnly = true)
    public ApplyResult validatePromo(String rawCode, long orderAmountCents, UUID partnerId) {
        return validatePromo(rawCode, orderAmountCents, partnerId, null);
    }

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager em;

    /** @param userId покупатель; null — не проверяем, пользовался ли он кодом. */
    @Transactional(readOnly = true)
    public ApplyResult validatePromo(String rawCode, long orderAmountCents, UUID partnerId, UUID userId) {
        String code = rawCode == null ? "" : rawCode.trim().toUpperCase();
        Promocode p = code.isEmpty() ? null : promos.findByCode(code)
                .or(() -> promos.findByCode(rawCode.trim())).orElse(null);
        if (p == null) return ApplyResult.fail("PROMO_NOT_FOUND", "Такого промокода нет — проверьте написание");
        Instant now = Instant.now();
        if (!p.isActive()) return ApplyResult.fail("PROMO_INACTIVE", "Промокод больше не действует");
        if (p.getValidFrom() != null && p.getValidFrom().isAfter(now)) {
            return ApplyResult.fail("PROMO_NOT_STARTED", "Промокод начнёт действовать позже");
        }
        if (p.getValidTo() != null && p.getValidTo().isBefore(now)) {
            return ApplyResult.fail("PROMO_EXPIRED", "Срок действия промокода закончился");
        }
        if (p.getMaxUses() != null && p.getUsesCount() >= p.getMaxUses()) {
            return ApplyResult.fail("PROMO_EXHAUSTED", "Промокод уже использовали максимальное число раз");
        }
        if (userId != null) {
            Number used = (Number) em.createNativeQuery(
                            "SELECT count(*) FROM loyalty.promocode_usages WHERE promocode_id = :pid AND user_id = :uid")
                    .setParameter("pid", p.getId()).setParameter("uid", userId).getSingleResult();
            if (used.longValue() > 0) {
                return ApplyResult.fail("PROMO_ALREADY_USED", "Вы уже использовали этот промокод");
            }
        }
        if (p.getPartnerId() != null && partnerId != null && !p.getPartnerId().equals(partnerId)) {
            return ApplyResult.fail("PROMO_WRONG_PARTNER", "Промокод действует только в одном заведении");
        }
        if (p.getMinOrderAmount() != null) {
            BigDecimal minCents = p.getMinOrderAmount().movePointRight(2);
            if (BigDecimal.valueOf(orderAmountCents).compareTo(minCents) < 0) {
                return ApplyResult.fail("PROMO_MIN_AMOUNT",
                        "Промокод действует от " + p.getMinOrderAmount().stripTrailingZeros().toPlainString() + " ₸");
            }
        }
        long discountCents = switch (p.getType()) {
            case PERCENTAGE -> p.getValue().multiply(BigDecimal.valueOf(orderAmountCents))
                    .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValueExact();
            case FIXED -> p.getValue().movePointRight(2).longValueExact();
            case FREE_BOX -> orderAmountCents;
        };
        // нельзя дать скидку больше суммы заказа
        discountCents = Math.min(discountCents, orderAmountCents);
        String label = switch (p.getType()) {
            case PERCENTAGE -> "Скидка " + p.getValue().stripTrailingZeros().toPlainString() + "%";
            case FIXED -> "Скидка " + p.getValue().stripTrailingZeros().toPlainString() + " ₸";
            case FREE_BOX -> "Бокс в подарок";
        };
        return new ApplyResult(true, discountCents, null, null, label, p);
    }

    public record ApplyResult(boolean valid, long discountCents, String error, String errorCode,
                              String label, Promocode promo) {
        public ApplyResult(boolean valid, long discountCents, String error) {
            this(valid, discountCents, error, null, null, null);
        }

        static ApplyResult fail(String code, String message) {
            return new ApplyResult(false, 0, message, code, null, null);
        }
    }
}
