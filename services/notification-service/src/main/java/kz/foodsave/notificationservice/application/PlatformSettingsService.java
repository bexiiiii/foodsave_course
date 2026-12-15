package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.domain.PlatformNotificationSetting;
import kz.foodsave.notificationservice.domain.Repos;
import kz.foodsave.notificationservice.peak.PeakDigestConfig;
import kz.foodsave.notificationservice.peak.PeakWindow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Выключатели типов уведомлений на всю платформу (админка → «Уведомления»).
 *
 * <p>Читаются на каждой отправке, поэтому держим копию в памяти и
 * перечитываем раз в 30 секунд — так переключатель доходит и до других
 * экземпляров сервиса без общего кэша. Нет строки — тип включён.</p>
 */
@Service
public class PlatformSettingsService {

    private static final Logger log = LoggerFactory.getLogger(PlatformSettingsService.class);
    private static final Duration TTL = Duration.ofSeconds(30);

    private final Repos.PlatformNotificationSettingRepo repo;
    private final PeakDigestConfig peak;
    private volatile Map<String, PlatformNotificationSetting> cache = Map.of();
    private volatile Instant loadedAt = Instant.EPOCH;

    public PlatformSettingsService(Repos.PlatformNotificationSettingRepo repo, PeakDigestConfig peak) {
        this.repo = repo;
        this.peak = peak;
    }

    /**
     * @param sendTime «HH:mm» по Алматы для типов по расписанию (подборка в пик), иначе null
     * @param scheduled тип отправляется по расписанию — в админке у него поле времени
     */
    public record Row(String type, String audience, String title, String hint, boolean enabled,
                      Instant updatedAt, boolean scheduled, String sendTime) {}

    /** Самое раннее и самое позднее время подборки: маркетинг с 21:00 до 09:00 не уходит. */
    public static final LocalTime SEND_TIME_MIN = LocalTime.of(9, 0);
    public static final LocalTime SEND_TIME_MAX = LocalTime.of(20, 30);

    /** Время отправки типа по расписанию, если его меняли в админке. */
    public Optional<LocalTime> sendTime(String type) {
        PlatformNotificationSetting s = current().get(type);
        if (s == null || s.getSendTime() == null || s.getSendTime().isBlank()) return Optional.empty();
        try {
            return Optional.of(LocalTime.parse(s.getSendTime()));
        } catch (Exception e) {
            log.warn("bad send_time '{}' for {}", s.getSendTime(), type);
            return Optional.empty();
        }
    }

    /** Разрешён ли шаблон. Шаблоны вне каталога выключателю не подчиняются. */
    public boolean templateEnabled(String templateId) {
        return NotificationCatalog.ofTemplate(templateId).map(t -> typeEnabled(t.type())).orElse(true);
    }

    public boolean typeEnabled(String type) {
        PlatformNotificationSetting s = current().get(type);
        return s == null || s.isEnabled();
    }

    @Transactional(readOnly = true)
    public List<Row> list() {
        Map<String, PlatformNotificationSetting> fresh = reload();
        return NotificationCatalog.TYPES.stream().map(t -> {
            PlatformNotificationSetting s = fresh.get(t.type());
            Optional<PeakWindow> window = PeakWindow.ofType(t.type());
            String time = window.map(w -> s != null && s.getSendTime() != null && !s.getSendTime().isBlank()
                    ? s.getSendTime() : peak.defaultTime(w).toString()).orElse(null);
            return new Row(t.type(), t.audience().name(), t.title(), t.hint(),
                    s == null || s.isEnabled(), s == null ? null : s.getUpdatedAt(), window.isPresent(), time);
        }).toList();
    }

    @Transactional
    public List<Row> update(Map<String, Boolean> changes, UUID by) {
        return update(changes, Map.of(), by);
    }

    /**
     * @param sendTimes тип → «HH:mm»; только для типов по расписанию, формат и
     *                  диапазон проверяет контроллер
     */
    @Transactional
    public List<Row> update(Map<String, Boolean> changes, Map<String, String> sendTimes, UUID by) {
        for (var e : changes.entrySet()) {
            if (NotificationCatalog.ofType(e.getKey()).isEmpty() || e.getValue() == null) continue;
            PlatformNotificationSetting s = repo.findById(e.getKey()).orElse(null);
            if (s == null) s = new PlatformNotificationSetting(e.getKey(), e.getValue(), by);
            else s.set(e.getValue(), by);
            repo.save(s);
            log.info("platform notification type {} -> {} by {}", e.getKey(), e.getValue(), by);
        }
        for (var e : sendTimes.entrySet()) {
            if (PeakWindow.ofType(e.getKey()).isEmpty() || e.getValue() == null) continue;
            PlatformNotificationSetting s = repo.findById(e.getKey())
                    .orElseGet(() -> new PlatformNotificationSetting(e.getKey(), true, by));
            s.setSendTime(e.getValue(), by);
            repo.save(s);
            log.info("platform notification type {} send time -> {} by {}", e.getKey(), e.getValue(), by);
        }
        repo.flush();
        return list();
    }

    private Map<String, PlatformNotificationSetting> current() {
        if (Duration.between(loadedAt, Instant.now()).compareTo(TTL) > 0) {
            try {
                reload();
            } catch (Exception e) {
                // База недоступна — работаем по последней копии, а не молчим всем подряд.
                log.warn("platform notification settings reload failed: {}", e.getMessage());
            }
        }
        return cache;
    }

    private Map<String, PlatformNotificationSetting> reload() {
        Map<String, PlatformNotificationSetting> m = new HashMap<>();
        for (PlatformNotificationSetting s : repo.findAll()) m.put(s.getType(), s);
        cache = Map.copyOf(m);
        loadedAt = Instant.now();
        return cache;
    }
}
