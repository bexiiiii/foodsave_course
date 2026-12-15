package kz.foodsave.analyticsservice.domain;

import java.util.UUID;

/** Сырьё для расчёта Quality Score партнёра. */
public record QualityCounts(UUID partnerId, long total, long completed, long cancelled) {
    public QualityCounts(UUID partnerId, Number total, Number completed, Number cancelled) {
        this(partnerId, asLong(total), asLong(completed), asLong(cancelled));
    }

    private static long asLong(Number value) {
        return value == null ? 0L : value.longValue();
    }
}
