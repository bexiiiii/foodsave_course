package kz.foodsave.analyticsservice.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TopPartner(UUID partnerId,
                         long totalOrders,
                         long completedOrders,
                         BigDecimal gmv,
                         BigDecimal partnerPayout,
                         BigDecimal avgOrderValue,
                         long savedFoodGrams,
                         Instant lastOrderAt) {}
