package kz.foodsave.notificationservice.peak;

import kz.foodsave.notificationservice.application.PlatformSettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Раз в минуту проверяет, не пора ли отправить подборку окна.
 *
 * <p>Время окна — из админки (platform_notification_settings.send_time), если
 * его там меняли, иначе из foodsave.notification.peak.*. Тик минутный, а не
 * cron на точное время, чтобы новое время из админки подхватывалось без
 * перезапуска. Отправить можно в течение {@code catch-up-minutes} после
 * назначенного времени (сервис перезапускался); Redis-ключ на день и окно не
 * даёт отправить дважды — ни повторным тиком, ни вторым экземпляром сервиса.</p>
 */
@Component
public class PeakDigestScheduler {

    private static final Logger log = LoggerFactory.getLogger(PeakDigestScheduler.class);
    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    static final Duration RUN_LOCK_TTL = Duration.ofHours(20);

    private final PeakDigestService digest;
    private final PeakDigestConfig config;
    private final PlatformSettingsService platform;
    private final StringRedisTemplate redis;

    public PeakDigestScheduler(PeakDigestService digest, PeakDigestConfig config,
                               PlatformSettingsService platform, StringRedisTemplate redis) {
        this.digest = digest;
        this.config = config;
        this.platform = platform;
        this.redis = redis;
    }

    @Scheduled(cron = "${foodsave.notification.peak.tick-cron:0 * * * * *}", zone = "Asia/Almaty")
    public void tick() {
        if (!config.enabled()) return;
        ZonedDateTime now = ZonedDateTime.now(KZ);
        for (PeakWindow w : PeakWindow.values()) {
            try {
                if (!config.enabled(w) || !platform.typeEnabled(w.templateId())) continue;
                LocalTime at = platform.sendTime(w.templateId()).orElse(config.defaultTime(w));
                if (!due(now.toLocalTime(), at, config.catchUp())) continue;
                String lock = "peak:digest:run:" + w.campaign() + ":" + now.toLocalDate();
                if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(lock, now.toString(), RUN_LOCK_TTL))) continue;
                log.info("PEAK_DIGEST_START campaign={} scheduled={} now={}", w.campaign(), at, now.toLocalTime());
                digest.run(w);
            } catch (Exception e) {
                log.warn("peak digest {} failed: {}", w.campaign(), e.getMessage(), e);
            }
        }
    }

    /** Наступило ли время окна: от {@code at} включительно и не позже {@code at + catchUp}. */
    static boolean due(LocalTime now, LocalTime at, Duration catchUp) {
        LocalTime until = at.plus(catchUp);
        if (until.isBefore(at)) return !now.isBefore(at) || now.isBefore(until);   // через полночь
        return !now.isBefore(at) && now.isBefore(until);
    }
}
