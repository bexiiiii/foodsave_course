package kz.foodsave.analyticsservice.domain;

public record HourCount(short hour, long count) {
    public HourCount(Number hour, Number count) {
        this(hour.shortValue(), count.longValue());
    }
}
