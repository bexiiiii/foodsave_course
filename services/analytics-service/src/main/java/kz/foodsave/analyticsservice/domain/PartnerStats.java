package kz.foodsave.analyticsservice.domain;

import java.math.BigDecimal;

public record PartnerStats(long totalOrders, BigDecimal gmv, long savedFoodGrams, BigDecimal avgOrderValue) {
    public PartnerStats(Number totalOrders, BigDecimal gmv, Number savedFoodGrams, Number avgOrderValue) {
        this(totalOrders.longValue(), gmv, savedFoodGrams.longValue(), toBigDecimal(avgOrderValue));
    }

    private static BigDecimal toBigDecimal(Number value) {
        if (value == null) return BigDecimal.ZERO;
        if (value instanceof BigDecimal decimal) return decimal;
        return BigDecimal.valueOf(value.doubleValue());
    }
}
