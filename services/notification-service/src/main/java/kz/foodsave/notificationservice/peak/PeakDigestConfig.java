package kz.foodsave.notificationservice.peak;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalTime;

/**
 * foodsave.notification.peak.* — время по Алматы и выключатели окон по
 * умолчанию. Админка может переопределить время и выключить окно
 * (platform_notification_settings), конфиг — запасное значение и
 * аварийный выключатель всей подборки.
 */
@Component
public class PeakDigestConfig {

    private final boolean enabled;
    private final boolean lunchEnabled;
    private final boolean eveningEnabled;
    private final LocalTime lunchTime;
    private final LocalTime eveningTime;
    private final Duration minLead;
    private final Duration catchUp;

    public PeakDigestConfig(@Value("${foodsave.notification.peak.enabled:true}") boolean enabled,
                            @Value("${foodsave.notification.peak.lunch.enabled:true}") boolean lunchEnabled,
                            @Value("${foodsave.notification.peak.lunch.time:11:30}") String lunchTime,
                            @Value("${foodsave.notification.peak.evening.enabled:true}") boolean eveningEnabled,
                            @Value("${foodsave.notification.peak.evening.time:18:00}") String eveningTime,
                            @Value("${foodsave.notification.peak.min-lead-minutes:45}") long minLeadMinutes,
                            @Value("${foodsave.notification.peak.catch-up-minutes:15}") long catchUpMinutes) {
        this.enabled = enabled;
        this.lunchEnabled = lunchEnabled;
        this.eveningEnabled = eveningEnabled;
        this.lunchTime = LocalTime.parse(lunchTime);
        this.eveningTime = LocalTime.parse(eveningTime);
        this.minLead = Duration.ofMinutes(minLeadMinutes);
        this.catchUp = Duration.ofMinutes(Math.max(1, catchUpMinutes));
    }

    /** Аварийный выключатель всей подборки (оба окна). */
    public boolean enabled() { return enabled; }

    public boolean enabled(PeakWindow w) {
        return enabled && (w == PeakWindow.LUNCH ? lunchEnabled : eveningEnabled);
    }

    public LocalTime defaultTime(PeakWindow w) {
        return w == PeakWindow.LUNCH ? lunchTime : eveningTime;
    }

    /** Бокс попадает в подборку, только если до конца окна выдачи больше этого. */
    public Duration minLead() { return minLead; }

    /** Сколько после назначенного времени ещё можно отправить (сервис перезапускался, тик опоздал). */
    public Duration catchUp() { return catchUp; }
}
