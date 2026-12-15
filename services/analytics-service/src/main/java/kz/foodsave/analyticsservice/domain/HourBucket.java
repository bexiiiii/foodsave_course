package kz.foodsave.analyticsservice.domain;

/**
 * Ячейка heatmap: день недели (1=Mon..7=Sun) × час (0..23) → count.
 * Все таймстампы в UTC; фронт переводит в TZ партнёра/города.
 */
public record HourBucket(short dow, short hour, long count) {
    public HourBucket(Number dow, Number hour, Number count) {
        this(dow.shortValue(), hour.shortValue(), count.longValue());
    }
}
