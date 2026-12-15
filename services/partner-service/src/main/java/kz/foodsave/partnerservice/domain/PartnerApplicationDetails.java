package kz.foodsave.partnerservice.domain;

import java.util.List;

/**
 * Необязательные данные заявки, хранятся в jsonb-колонке {@code details}.
 * Время — строкой «HH:mm»: в jsonb не зависим от настроек java.time у маппера.
 *
 * @param cuisineSlugs  кухни — слаги каталога с kind=DISH
 * @param workingDays   рабочие дни, ISO: 1=Пн … 7=Вс; пусто — каждый день
 * @param schedule      часы по дням, когда они отличаются от общих
 * @param legalName     юридическое название
 * @param bin           БИН/ИИН, 12 цифр
 * @param ownershipType форма собственности: ИП, ТОО…
 */
public record PartnerApplicationDetails(
        List<String> cuisineSlugs,
        List<Integer> workingDays,
        List<DayHours> schedule,
        String legalName,
        String bin,
        String ownershipType
) {

    /** Часы одного дня. close раньше open — работа через полночь. */
    public record DayHours(Integer day, String open, String close) {}

    public static final PartnerApplicationDetails EMPTY =
            new PartnerApplicationDetails(List.of(), List.of(), List.of(), null, null, null);

    public PartnerApplicationDetails {
        cuisineSlugs = cuisineSlugs == null ? List.of() : List.copyOf(cuisineSlugs);
        workingDays = workingDays == null ? List.of() : List.copyOf(workingDays);
        schedule = schedule == null ? List.of() : List.copyOf(schedule);
    }

    /** Не getter-имя: иначе Jackson запишет в jsonb лишнее поле «empty». */
    public boolean nothingFilled() {
        return cuisineSlugs.isEmpty() && workingDays.isEmpty() && schedule.isEmpty()
                && legalName == null && bin == null && ownershipType == null;
    }
}
