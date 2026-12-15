package kz.foodsave.boxservice.application;

import kz.foodsave.boxservice.domain.PlatformSetting;
import kz.foodsave.boxservice.domain.PlatformSettingRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * A/B-тесты приложения, которыми управляет админка («Настройки → A/B-тесты»).
 * Режим теста читает приложение при запуске: так тест можно выключить, раскатить
 * на всех или оставить 50/50 без новой сборки и без Firebase.
 */
@Service
@Transactional
public class ExperimentService {

    public enum Mode {
        /** Как настроено в Firebase Remote Config (поведение до появления этого раздела). */
        AUTO,
        /** Тест выключен: все видят обычный вариант. */
        OFF,
        /** Половина покупателей видит обычный вариант, половина — новый. */
        TEST,
        /** Новый вариант показывается всем. */
        ON
    }

    public record Definition(String id, String title, String control, String variant) {}

    /** id совпадают с идентификаторами экспериментов в приложении. */
    public static final List<Definition> DEFINITIONS = List.of(
            new Definition("foodsave_product_card_v2", "Кнопка «В корзину» на карточке бокса",
                    "Круглая кнопка «+» на фото", "Большая кнопка «В корзину» под карточкой"),
            new Definition("foodsave_box_contents", "Состав бокса на карточке",
                    "Состав виден только на странице бокса", "Строка с позициями бокса прямо на карточке"),
            new Definition("growth_home_v2", "Главная: новая подача баннеров",
                    "Текущая главная", "Вариант главной для роста конверсии"));

    public record Row(String id, String title, String control, String variant, Mode mode,
                      Instant updatedAt, String updatedByName) {}

    private static final String PREFIX = "experiment.";

    private final PlatformSettingRepository repo;

    public ExperimentService(PlatformSettingRepository repo) {
        this.repo = repo;
    }

    @Transactional(readOnly = true)
    public List<Row> list() {
        return DEFINITIONS.stream().map(d -> row(d, repo.findById(PREFIX + d.id()))).toList();
    }

    public Row update(String id, String mode, UUID by, String byName) {
        Definition d = DEFINITIONS.stream().filter(x -> x.id().equals(id)).findFirst()
                .orElseThrow(() -> new FoodSaveException("BAD_REQUEST", "Неизвестный тест: " + id));
        Mode value = parse(mode);
        if (value == null) {
            throw new FoodSaveException("BAD_REQUEST", "Режим теста: AUTO, OFF, TEST или ON");
        }
        PlatformSetting s = repo.findById(PREFIX + id)
                .orElseGet(() -> new PlatformSetting(PREFIX + id, Mode.AUTO.name()));
        s.change(value.name(), by, byName);
        repo.save(s);
        return row(d, Optional.of(s));
    }

    private static Mode parse(String raw) {
        if (raw == null) return null;
        try {
            return Mode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Row row(Definition d, Optional<PlatformSetting> s) {
        Mode mode = s.map(x -> parse(x.getValue())).orElse(null);
        return new Row(d.id(), d.title(), d.control(), d.variant(), mode == null ? Mode.AUTO : mode,
                s.map(PlatformSetting::getUpdatedAt).orElse(null),
                s.map(PlatformSetting::getUpdatedByName).orElse(null));
    }
}
