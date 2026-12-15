package kz.foodsave.analyticsservice.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;

/**
 * Ежедневный отчёт за вчера — по умолчанию в 09:00 по Алматы
 * ({@code foodsave.reports.daily.cron}, «-» выключает совсем).
 * Без получателей в конфиге джоб ничего не делает.
 *
 * <p>Ключ в Redis на дату — чтобы при двух репликах analytics-service
 * или рестарте в 09:00 команда не получила отчёт дважды.</p>
 */
@Component
public class DailyReportJob {

    private static final Logger log = LoggerFactory.getLogger(DailyReportJob.class);

    private final DailyReportService reports;
    private final StringRedisTemplate redis;

    public DailyReportJob(DailyReportService reports, StringRedisTemplate redis) {
        this.reports = reports;
        this.redis = redis;
    }

    @Scheduled(cron = "${foodsave.reports.daily.cron:0 0 9 * * *}", zone = "Asia/Almaty")
    public void run() {
        if (!reports.recipientsConfigured()) {
            log.info("daily report skipped: no recipients configured");
            return;
        }
        LocalDate day = DailyReportService.yesterday();
        if (!claim(day)) {
            log.info("daily report for {} already sent by another instance", day);
            return;
        }
        try {
            reports.send(day, "SCHEDULED", null);
        } catch (Exception e) {
            release(day);
            log.error("daily report for {} failed: {}", day, e.getMessage(), e);
        }
    }

    private boolean claim(LocalDate day) {
        try {
            Boolean first = redis.opsForValue().setIfAbsent(key(day), "1", Duration.ofHours(36));
            return Boolean.TRUE.equals(first);
        } catch (Exception e) {
            // Redis лёг — лучше отправить (возможно, дважды), чем не отправить вовсе.
            log.warn("daily report lock unavailable, sending anyway: {}", e.getMessage());
            return true;
        }
    }

    private void release(LocalDate day) {
        try {
            redis.delete(key(day));
        } catch (Exception ignored) {
            // не критично: ключ истечёт сам
        }
    }

    private static String key(LocalDate day) {
        return "analytics:daily-report:sent:" + day;
    }
}
