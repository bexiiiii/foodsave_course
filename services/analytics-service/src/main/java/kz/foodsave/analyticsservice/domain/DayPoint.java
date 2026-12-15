package kz.foodsave.analyticsservice.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Точка графика «по дням»: сколько заказов и на какую сумму. Сотруднику без
 * прав владельца сумма не отдаётся — в {@code gmv} приходит null.
 */
public record DayPoint(LocalDate date, long orders, BigDecimal gmv) {
    public DayPoint withoutMoney() {
        return new DayPoint(date, orders, null);
    }
}
