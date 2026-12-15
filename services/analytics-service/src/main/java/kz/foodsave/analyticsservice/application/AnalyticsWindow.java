package kz.foodsave.analyticsservice.application;

import kz.foodsave.shared.domain.exception.FoodSaveException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/**
 * Окно аналитики [from, to) и дни Алматы, которые оно покрывает.
 *
 * <p>Два вида окон: скользящее «последние N дней до текущего момента» (старые
 * параметры {@code period=7d} / {@code days=7}) и календарное «с 12 по 25 октября
 * включительно» (новые {@code from=2026-10-12&to=2026-10-25}). Календарное окно
 * начинается в полночь первого дня по Алматы и заканчивается в полночь после
 * последнего, поэтому дневные ряды получают ровно по точке на каждый день.
 *
 * @param from     начало, включительно
 * @param to       конец, не включительно
 * @param firstDay первый день окна по Алматы
 * @param lastDay  последний день окна по Алматы (включительно)
 * @param dated    true — окно задано датами from/to, false — скользящее «последние N дней»
 */
public record AnalyticsWindow(Instant from, Instant to, LocalDate firstDay, LocalDate lastDay, boolean dated) {

    public static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    /** Больше года за раз не считаем: и запросы тяжёлые, и графики нечитаемые. */
    public static final int MAX_DAYS = 366;

    /**
     * Окно из параметров from/to (YYYY-MM-DD, включительно по Алматы).
     *
     * @return null, если ни from, ни to не переданы — тогда работают старые period/days
     * @throws FoodSaveException VALIDATION_ERROR (400) при неверном формате, from &gt; to
     *                           или окне длиннее {@link #MAX_DAYS} дней
     */
    public static AnalyticsWindow ofDates(String from, String to) {
        boolean hasFrom = from != null && !from.isBlank();
        boolean hasTo = to != null && !to.isBlank();
        if (!hasFrom && !hasTo) return null;
        if (!hasFrom || !hasTo) {
            throw new FoodSaveException("VALIDATION_ERROR", "Параметры from и to передаются вместе (YYYY-MM-DD)");
        }
        LocalDate first = parseDay("from", from);
        LocalDate last = parseDay("to", to);
        if (first.isAfter(last)) {
            throw new FoodSaveException("VALIDATION_ERROR", "from не может быть позже to");
        }
        long days = ChronoUnit.DAYS.between(first, last) + 1;
        if (days > MAX_DAYS) {
            throw new FoodSaveException("VALIDATION_ERROR",
                    "Период не может быть длиннее " + MAX_DAYS + " дней");
        }
        return ofDays(first, last);
    }

    /** Календарное окно по дням Алматы [first, last] включительно. */
    public static AnalyticsWindow ofDays(LocalDate first, LocalDate last) {
        return new AnalyticsWindow(first.atStartOfDay(KZ).toInstant(),
                last.plusDays(1).atStartOfDay(KZ).toInstant(), first, last, true);
    }

    /** Скользящее окно «последние N дней до текущего момента» (старый days=N). */
    public static AnalyticsWindow lastDays(int days, Clock clock) {
        Instant now = clock.instant();
        Instant from = now.minus(Duration.ofDays(Math.max(1, days)));
        return new AnalyticsWindow(from, now, LocalDate.ofInstant(from, KZ), LocalDate.ofInstant(now, KZ), false);
    }

    public static AnalyticsWindow lastDays(int days) {
        return lastDays(days, Clock.systemUTC());
    }

    /** Скользящее окно по старому period=1d|7d|30d|90d|365d (и day|week|month|quarter|year). */
    public static AnalyticsWindow ofPeriod(String period, Clock clock) {
        return lastDays(periodDays(period), clock);
    }

    public static AnalyticsWindow ofPeriod(String period) {
        return ofPeriod(period, Clock.systemUTC());
    }

    /** from/to, если переданы, иначе days=N (скользящее окно). */
    public static AnalyticsWindow resolve(String from, String to, int days) {
        AnalyticsWindow w = ofDates(from, to);
        return w != null ? w : lastDays(days);
    }

    /** from/to, если переданы, иначе period=7d и т.п. (скользящее окно). */
    public static AnalyticsWindow resolve(String from, String to, String period) {
        AnalyticsWindow w = ofDates(from, to);
        return w != null ? w : ofPeriod(period);
    }

    static int periodDays(String period) {
        if (period == null) return 30;
        return switch (period.toLowerCase()) {
            case "day", "1d" -> 1;
            case "week", "7d" -> 7;
            case "month", "30d" -> 30;
            case "quarter", "90d" -> 90;
            case "year", "365d" -> 365;
            default -> 30;
        };
    }

    /** Сколько дней в окне: для календарного — число дат, для скользящего — длина в сутках. */
    public long days() {
        if (dated) return ChronoUnit.DAYS.between(firstDay, lastDay) + 1;
        return Math.max(1, Duration.between(from, to).toDays());
    }

    /** Окно той же длины непосредственно перед этим (для сравнения «к предыдущему периоду»). */
    public AnalyticsWindow previous() {
        if (dated) {
            long n = days();
            return ofDays(firstDay.minusDays(n), firstDay.minusDays(1));
        }
        Instant prevFrom = from.minus(Duration.between(from, to));
        return new AnalyticsWindow(prevFrom, from, LocalDate.ofInstant(prevFrom, KZ),
                LocalDate.ofInstant(from, KZ), false);
    }

    private static LocalDate parseDay(String name, String value) {
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw new FoodSaveException("VALIDATION_ERROR",
                    "Параметр " + name + " должен быть датой YYYY-MM-DD: " + value);
        }
    }
}
