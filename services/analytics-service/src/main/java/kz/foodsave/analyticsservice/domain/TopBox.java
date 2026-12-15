package kz.foodsave.analyticsservice.domain;

import java.math.BigDecimal;
import java.util.UUID;

public record TopBox(UUID boxId, UUID partnerId, long ordersCount, BigDecimal gmv) {
    public TopBox(UUID boxId, UUID partnerId, Number ordersCount, BigDecimal gmv) {
        this(boxId, partnerId, ordersCount.longValue(), gmv);
    }
}
