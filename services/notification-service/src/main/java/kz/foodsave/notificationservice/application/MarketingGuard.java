package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.application.MarketingPolicy.Priority;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Правила частоты маркетинговых пушей покупателю — одни на все пути отправки:
 * шаблонные пуши (избранное, корзина, подборка, возврат), рассылки из админки и
 * сообщения автоматизаций.
 *
 * <ul>
 *   <li>не больше {@link #DAILY_CAP} в сутки и {@link #WEEKLY_CAP} за 7 дней (по Алматы);</li>
 *   <li>между пушами {@link #MIN_GAP}; более важный пуш (см. {@link Priority}) может уйти
 *       уже через {@link #PRIORITY_GAP} после менее важного;</li>
 *   <li>не в тихие часы платформы 21:00–09:00;</li>
 *   <li>контрольная группа ({@link #inControlGroup}) маркетинговых пушей не получает.</li>
 * </ul>
 *
 * <p>Лимит засчитывается ({@link #claim}) только когда пуш действительно есть куда
 * отправить, и возвращается ({@link #release}), если ни одно устройство его не приняло.</p>
 */
@Component
public class MarketingGuard {

    /** Не больше двух маркетинговых пушей в сутки на человека. */
    static final int DAILY_CAP = 2;
    /** Не больше пяти за семь дней (сегодня и шесть предыдущих). */
    static final int WEEKLY_CAP = 5;
    /** Между маркетинговыми пушами — минимум 4 часа. */
    static final Duration MIN_GAP = Duration.ofHours(4);
    /** Более важному пушу после менее важного достаточно 45 минут. */
    static final Duration PRIORITY_GAP = Duration.ofMinutes(45);
    /** Тихие часы по Алматы: маркетинг не шлём с 21:00 до 09:00. */
    static final int QUIET_FROM_HOUR = 21, QUIET_TO_HOUR = 9;
    static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    private static final Duration COUNT_TTL = Duration.ofDays(8);

    public static final String BY_PREFERENCES = "push suppressed by user preferences";
    public static final String QUIET_HOURS = "push suppressed: quiet hours";
    public static final String MIN_GAP_REASON = "push suppressed: min gap between marketing pushes";
    public static final String DAILY_CAP_REASON = "push suppressed by daily marketing cap";
    public static final String WEEKLY_CAP_REASON = "push suppressed by weekly marketing cap";
    public static final String CONTROL_GROUP = "push withheld: control group";

    private final StringRedisTemplate redis;
    private final int controlPercent;

    @Autowired
    public MarketingGuard(StringRedisTemplate redis,
                          @Value("${foodsave.notification.control-group-percent:10}") int controlPercent) {
        this.redis = redis;
        this.controlPercent = Math.max(0, Math.min(50, controlPercent));
    }

    public MarketingGuard(StringRedisTemplate redis) {
        this(redis, 10);
    }

    static boolean quietHour(int hour) {
        return hour >= QUIET_FROM_HOUR || hour < QUIET_TO_HOUR;
    }

    /**
     * Контрольная группа: постоянная по id пользователя доля людей, которым автоматические
     * маркетинговые пуши не отправляются — чтобы сравнивать их заказы с остальными.
     * Один и тот же человек всегда в одной группе.
     */
    public boolean inControlGroup(UUID userId) {
        return controlBucket(userId) < controlPercent;
    }

    /** 0..99, равномерно и стабильно по id. */
    static int controlBucket(UUID userId) {
        long h = userId.getMostSignificantBits() * 0x9E3779B97F4A7C15L + userId.getLeastSignificantBits();
        h ^= (h >>> 32);
        h *= 0xBF58476D1CE4E5B9L;
        h ^= (h >>> 29);
        return (int) Math.floorMod(h, 100L);
    }

    /** Почему сейчас нельзя (null — можно). Ничего не засчитывает. */
    public String check(UUID userId, Priority priority) {
        return check(userId, priority, ZonedDateTime.now(ALMATY));
    }

    String check(UUID userId, Priority priority, ZonedDateTime now) {
        if (quietHour(now.getHour())) return QUIET_HOURS;
        if (!gapPassed(redis.opsForValue().get(gapKey(userId)), priority, now.toInstant())) return MIN_GAP_REASON;
        List<String> counts = redis.opsForValue().multiGet(weekKeys(userId, now.toLocalDate()));
        long today = 0, week = 0;
        if (counts != null) {
            for (int i = 0; i < counts.size(); i++) {
                long n = parse(counts.get(i));
                week += n;
                if (i == 0) today = n;
            }
        }
        if (today >= DAILY_CAP) return DAILY_CAP_REASON;
        if (week >= WEEKLY_CAP) return WEEKLY_CAP_REASON;
        return null;
    }

    /**
     * Прошёл ли интервал после прошлого маркетингового пуша.
     *
     * @param last запись о прошлом пуше «rank:epochSeconds» или null, если его не было
     */
    static boolean gapPassed(String last, Priority priority, Instant now) {
        if (last == null || last.isBlank()) return true;
        Priority lastPriority = Priority.REACTIVATION;
        Instant lastAt;
        try {
            int sep = last.indexOf(':');
            if (sep < 0) return false;   // запись старого формата («1») — считаем, что пуш был только что
            lastPriority = Priority.ofRank(Integer.parseInt(last.substring(0, sep)));
            lastAt = Instant.ofEpochSecond(Long.parseLong(last.substring(sep + 1)));
        } catch (NumberFormatException e) {
            return false;
        }
        Duration since = Duration.between(lastAt, now);
        if (since.compareTo(MIN_GAP) >= 0) return true;
        return priority.higherThan(lastPriority) && since.compareTo(PRIORITY_GAP) >= 0;
    }

    /**
     * Засчитать пуш. Вызывать, когда устройство уже найдено, прямо перед отправкой.
     *
     * @return null — засчитано, можно отправлять; иначе причина отказа
     */
    public String claim(UUID userId, Priority priority) {
        return claim(userId, priority, ZonedDateTime.now(ALMATY));
    }

    String claim(UUID userId, Priority priority, ZonedDateTime now) {
        String blocked = check(userId, priority, now);
        if (blocked != null) return blocked;
        String mark = priority.rank() + ":" + now.toEpochSecond();
        String gapKey = gapKey(userId);
        // Первый пуш захватывает интервал атомарно: два события в одну секунду не дадут два пуша.
        Boolean first = redis.opsForValue().setIfAbsent(gapKey, mark, MIN_GAP);
        if (!Boolean.TRUE.equals(first)) {
            // Ключ уже есть: либо нас опередили, либо это более важный пуш поверх менее важного.
            if (!gapPassed(redis.opsForValue().get(gapKey), priority, now.toInstant())) return MIN_GAP_REASON;
            redis.opsForValue().set(gapKey, mark, MIN_GAP);
        }
        String countKey = countKey(userId, now.toLocalDate());
        Long count = redis.opsForValue().increment(countKey);
        if (count != null && count == 1L) redis.expire(countKey, COUNT_TTL);
        return null;
    }

    /** Отправка не удалась ни на одно устройство — вернуть засчитанное. */
    public void release(UUID userId) {
        release(userId, ZonedDateTime.now(ALMATY).toLocalDate());
    }

    void release(UUID userId, LocalDate day) {
        redis.delete(gapKey(userId));
        String countKey = countKey(userId, day);
        Long left = redis.opsForValue().decrement(countKey);
        if (left != null && left <= 0) redis.delete(countKey);
    }

    private static long parse(String s) {
        try {
            return s == null ? 0 : Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String gapKey(UUID userId) {
        return "push:marketing:last:" + userId;
    }

    private static String countKey(UUID userId, LocalDate day) {
        return "push:marketing:count:" + userId + ":" + day;
    }

    /** Ключи счётчиков за сегодня (первым) и шесть предыдущих дней. */
    static List<String> weekKeys(UUID userId, LocalDate today) {
        List<String> keys = new ArrayList<>(7);
        for (int i = 0; i < 7; i++) keys.add(countKey(userId, today.minusDays(i)));
        return keys;
    }
}
