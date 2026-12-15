package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.sender.PushSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Раз в сутки (ночью по Алматы) находит «тихие» удаления.
 *
 * <p>Мёртвый токен обнаруживается, только когда на него что-то отправили.
 * Тем, кто давно не открывал приложение, могут неделями ничего не слать —
 * и в аналитике они висят «установленными». Поэтому токены, которых не видели
 * {@code stale-days} дней, проверяем у FCM пушем validate_only (dryRun): ничего
 * не доставляется, а удалённое приложение отвечает UNREGISTERED.</p>
 *
 * <p>Плюс токены, которые не открывали {@code expire-after-days} дней (FCM сам
 * считает такие устаревшими), гасим с причиной EXPIRED_INACTIVE.</p>
 */
@Component
public class DeviceLifecycleJob {

    private static final Logger log = LoggerFactory.getLogger(DeviceLifecycleJob.class);
    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");

    private final DeviceRegistry registry;
    private final PushSender push;
    private final StringRedisTemplate redis;
    private final boolean enabled;
    private final int staleDays;
    private final int limit;
    private final int expireAfterDays;

    public DeviceLifecycleJob(DeviceRegistry registry, PushSender push, StringRedisTemplate redis,
                              @Value("${foodsave.notification.devices.validate-enabled:true}") boolean enabled,
                              @Value("${foodsave.notification.devices.stale-days:7}") int staleDays,
                              @Value("${foodsave.notification.devices.validate-limit:5000}") int limit,
                              @Value("${foodsave.notification.devices.expire-after-days:270}") int expireAfterDays) {
        this.registry = registry;
        this.push = push;
        this.redis = redis;
        this.enabled = enabled;
        this.staleDays = Math.max(1, staleDays);
        this.limit = Math.max(1, limit);
        this.expireAfterDays = expireAfterDays;
    }

    @Scheduled(cron = "${foodsave.notification.devices.validate-cron:0 40 4 * * *}", zone = "Asia/Almaty")
    public void nightly() {
        if (!enabled) return;
        // Один прогон в сутки, даже если инстансов несколько.
        String key = "notify:devices:lifecycle:" + LocalDate.now(KZ);
        try {
            Boolean first = redis.opsForValue().setIfAbsent(key, "1", Duration.ofHours(20));
            if (!Boolean.TRUE.equals(first)) return;
        } catch (Exception e) {
            log.warn("device lifecycle: redis lock unavailable, skipping run: {}", e.getMessage());
            return;
        }
        run();
    }

    /** Один прогон; результат — для логов и тестов. */
    public record RunResult(int expired, int checked, int dead, int alive, int errors) {}

    public RunResult run() {
        int expired = 0;
        try {
            expired = registry.expireInactive(expireAfterDays);
        } catch (Exception e) {
            log.warn("device lifecycle: expire failed: {}", e.getMessage());
        }
        if (!push.canValidate()) {
            log.info("device lifecycle: expired={} (FCM validation skipped: dry-run mode or no SDK)", expired);
            return new RunResult(expired, 0, 0, 0, 0);
        }
        List<String> tokens = registry.staleTokens(staleDays, limit);
        List<PushSender.Outcome> outcomes = push.validateTokens(tokens);
        List<String> dead = new ArrayList<>();
        List<String> alive = new ArrayList<>();
        int errors = 0;
        for (PushSender.Outcome o : outcomes) {
            if (o.success()) alive.add(o.token());
            else if (o.permanent()) dead.add(o.token());
            else errors++;
        }
        int deadRows = registry.markDead(dead);
        registry.markValidated(alive);
        log.info("device lifecycle: expired={} checked={} dead={} (rows {}) alive={} errors={}",
                expired, tokens.size(), dead.size(), deadRows, alive.size(), errors);
        return new RunResult(expired, tokens.size(), dead.size(), alive.size(), errors);
    }
}
