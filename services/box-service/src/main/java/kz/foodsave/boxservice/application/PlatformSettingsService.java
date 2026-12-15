package kz.foodsave.boxservice.application;

import kz.foodsave.boxservice.domain.PlatformSetting;
import kz.foodsave.boxservice.domain.PlatformSettingRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Настройки платформы, которые меняются из админки («Настройки → Время выдачи»).
 *
 * <p>Каждая настройка описана здесь: ключ, границы и значение по умолчанию.
 * Если строки в БД нет или там мусор — берётся значение по умолчанию, чтобы
 * создание боксов не ломалось из-за настройки.</p>
 */
@Service
@Transactional
public class PlatformSettingsService {

    /** Окно выдачи по умолчанию для шаблонов и боксов по расписанию, минуты. */
    public static final String DEFAULT_PICKUP_DURATION = "box.default_pickup_duration_minutes";

    public record Definition(String key, String title, String description, String unit,
                             int min, int max, int defaultValue) {}

    public static final List<Definition> DEFINITIONS = List.of(
            new Definition(DEFAULT_PICKUP_DURATION, "Окно выдачи по умолчанию",
                    "Длительность окна самовывоза для нового шаблона бокса, если заведение не указало свою. "
                            + "Боксы по расписанию берут окно из шаблона.",
                    "minutes", 30, 1440, 240));

    private static final Map<String, Definition> BY_KEY = DEFINITIONS.stream()
            .collect(Collectors.toMap(Definition::key, Function.identity()));

    public record Row(String key, String title, String description, String unit, int min, int max,
                      int defaultValue, int value, Instant updatedAt, UUID updatedBy, String updatedByName) {}

    private final PlatformSettingRepository repo;

    public PlatformSettingsService(PlatformSettingRepository repo) {
        this.repo = repo;
    }

    @Transactional(readOnly = true)
    public int defaultPickupDurationMinutes() {
        return intValue(BY_KEY.get(DEFAULT_PICKUP_DURATION));
    }

    @Transactional(readOnly = true)
    public List<Row> list() {
        return DEFINITIONS.stream().map(d -> row(d, repo.findById(d.key()))).toList();
    }

    public Row update(String key, Integer value, UUID by, String byName) {
        Definition d = BY_KEY.get(key);
        if (d == null) throw new FoodSaveException("BAD_REQUEST", "Неизвестная настройка: " + key);
        if (value == null || value < d.min() || value > d.max()) {
            throw new FoodSaveException("BAD_REQUEST",
                    d.title() + ": значение от " + d.min() + " до " + d.max());
        }
        PlatformSetting s = repo.findById(key).orElseGet(() -> new PlatformSetting(key, String.valueOf(d.defaultValue())));
        s.change(String.valueOf(value), by, byName);
        repo.save(s);
        return row(d, Optional.of(s));
    }

    private int intValue(Definition d) {
        return repo.findById(d.key()).map(s -> parse(d, s.getValue())).orElse(d.defaultValue());
    }

    private static int parse(Definition d, String raw) {
        try {
            int v = Integer.parseInt(raw.trim());
            return v < d.min() || v > d.max() ? d.defaultValue() : v;
        } catch (RuntimeException e) {
            return d.defaultValue();
        }
    }

    private static Row row(Definition d, Optional<PlatformSetting> s) {
        return new Row(d.key(), d.title(), d.description(), d.unit(), d.min(), d.max(), d.defaultValue(),
                s.map(x -> parse(d, x.getValue())).orElse(d.defaultValue()),
                s.map(PlatformSetting::getUpdatedAt).orElse(null),
                s.map(PlatformSetting::getUpdatedBy).orElse(null),
                s.map(PlatformSetting::getUpdatedByName).orElse(null));
    }
}
