package kz.foodsave.notificationservice.peak;

import java.util.Arrays;
import java.util.Optional;

/**
 * Окна подборки в пик. У каждого свой шаблон (он же тип-выключатель в
 * «Настройки → Уведомления») и свой campaign id в deep link — по нему
 * приложение привязывает открытие пуша и покупку к рассылке.
 */
public enum PeakWindow {
    LUNCH("PEAK_DIGEST_LUNCH", "peak_lunch"),
    EVENING("PEAK_DIGEST_EVENING", "peak_evening");

    /** Шаблон и тип в каталоге платформенных выключателей — одно и то же имя. */
    private final String templateId;
    private final String campaign;

    PeakWindow(String templateId, String campaign) {
        this.templateId = templateId;
        this.campaign = campaign;
    }

    public String templateId() { return templateId; }

    public String campaign() { return campaign; }

    public static Optional<PeakWindow> ofType(String type) {
        return Arrays.stream(values()).filter(w -> w.templateId.equals(type)).findFirst();
    }
}
