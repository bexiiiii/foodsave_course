package kz.foodsave.analyticsservice.domain;

import java.math.BigDecimal;

public record PlatformStats(long activeUsers, long activePartners, long totalOrders,
                            BigDecimal gmv, long savedFoodGrams) {
    public PlatformStats(Number activeUsers, Number activePartners, Number totalOrders,
                         BigDecimal gmv, Number savedFoodGrams) {
        this(activeUsers.longValue(), activePartners.longValue(), totalOrders.longValue(),
                gmv, savedFoodGrams.longValue());
    }
}
