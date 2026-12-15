package kz.foodsave.boxservice.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;

/**
 * Продление окна выдачи до закрытия заведения.
 *
 * <p>Старые версии приложения партнёра не дают выбрать конец выдачи после полуночи,
 * поэтому заведение, которое работает до 01:00, ставит максимум — 23:45…23:55. Покупатель
 * в итоге видит «забрать до 23:55», хотя заведение открыто ещё час. Если конец окна попал
 * в последние 15 минут суток, а заведение в этот день закрывается после полуночи, конец
 * переносится на время закрытия. Любое другое время — выбор заведения, его не трогаем.</p>
 */
public final class PickupWindowExtension {

    static final ZoneId ZONE = ZoneId.of("Asia/Almaty");
    private static final LocalTime LAST_SLOT = LocalTime.of(23, 45);

    /** Часы одного дня недели; время — «HH:mm», как отдаёт partner-service. */
    public record Day(boolean working, LocalTime open, LocalTime close) {}

    private PickupWindowExtension() {}

    /**
     * @param hours график по дням недели ISO (1 — понедельник); пусто или null — график неизвестен
     * @return конец окна: исходный либо время закрытия на следующие сутки
     */
    public static Instant extend(Instant start, Instant end, Map<Integer, Day> hours) {
        if (start == null || end == null || hours == null || hours.isEmpty()) return end;
        ZonedDateTime endLocal = end.atZone(ZONE);
        if (endLocal.toLocalTime().isBefore(LAST_SLOT)) return end;
        LocalDate day = endLocal.toLocalDate();
        Day d = hours.get(day.getDayOfWeek().getValue());
        if (d == null || !d.working() || d.open() == null || d.close() == null) return end;
        // Закрытие не позже открытия — смена идёт через полночь (09:00–01:00, 10:00–00:00).
        if (d.close().isAfter(d.open())) return end;
        Instant closing = day.plusDays(1).atTime(d.close()).atZone(ZONE).toInstant();
        return closing.isAfter(end) ? closing : end;
    }
}
