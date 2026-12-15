package kz.foodsave.advertisingservice.application;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.WeekFields;
import java.util.Locale;
import java.util.UUID;

/**
 * Frequency capping через Redis. Counter сбрасывается каждую неделю.
 * Ключ: ad:freq:{userId}:{campaignId}:{isoYearWeek}
 */
@Component
public class FrequencyCap {

    private static final Duration TTL = Duration.ofDays(7);

    /**
     * Сколько времени повторный показ того же баннера тому же человеку не
     * считается новым. Лимит «7 в неделю» задуман как семь отдельных
     * случаев, когда человек увидел рекламу, а не семь перерисовок экрана.
     */
    private static final Duration SAME_VIEW_WINDOW = Duration.ofMinutes(30);

    private final StringRedisTemplate redis;

    public FrequencyCap(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public boolean tryShow(UUID userId, UUID campaignId, int capPerWeek) {
        if (capPerWeek <= 0 || userId == null) return true;
        String key = key(userId, campaignId);
        Long current = redis.opsForValue().get(key) != null
                ? Long.parseLong(redis.opsForValue().get(key))
                : 0L;
        return current < capPerWeek;
    }

    /**
     * Засчитывает показ, если этот человек не видел этот баннер последние
     * {@link #SAME_VIEW_WINDOW}.
     *
     * <p>Без этого лимит сгорал за минуту: приложение перерисовывает главный
     * экран каждые пару секунд и на каждой перерисовке отмечает показ. Семь
     * перерисовок — и баннеры пропадали у человека на неделю, при том что
     * API продолжал честно отвечать 200 с пустым списком.</p>
     */
    public void recordShown(UUID userId, UUID campaignId) {
        if (userId == null) return;
        String key = key(userId, campaignId);
        Long count = redis.opsForValue().increment(key);
        if (count != null && count == 1L) {
            redis.expire(key, TTL);
        }
    }

    /**
     * Первый ли это показ баннера человеку за последние {@link #SAME_VIEW_WINDOW}.
     * Отмечает просмотр, поэтому второй вызов в том же окне вернёт {@code false}.
     * Гостя различить нечем — для него каждый вызов считается новым.
     */
    public boolean markNewView(UUID userId, UUID campaignId) {
        if (userId == null) return true;
        String seenKey = "ad:seen:" + userId + ":" + campaignId;
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(seenKey, "1", SAME_VIEW_WINDOW));
    }

    private static String key(UUID userId, UUID campaignId) {
        LocalDate today = LocalDate.now();
        WeekFields w = WeekFields.of(Locale.ROOT);
        int year = today.get(w.weekBasedYear());
        int week = today.get(w.weekOfWeekBasedYear());
        return "ad:freq:" + userId + ":" + campaignId + ":" + year + "W" + week;
    }
}
