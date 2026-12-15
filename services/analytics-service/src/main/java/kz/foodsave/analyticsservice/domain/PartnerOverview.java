package kz.foodsave.analyticsservice.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Сводка аналитики кабинета партнёра за календарное окно и такое же окно перед ним.
 *
 * <p>Деньги ({@code gmv}) — null у сотрудника на выдаче без доступа к финансам.
 * Комиссии здесь нет: order_facts хранит только сумму заказа, ставку партнёр берёт
 * из payment-service ({@code /partners/me/commission}).
 *
 * @param firstDay      первый день окна (включительно)
 * @param lastDay       последний день окна (включительно)
 * @param timeZone      зона, в которой посчитаны дни и часы
 * @param current       итоги окна
 * @param previous      итоги предыдущего окна той же длины
 * @param daily         по точке на каждый день окна, включая пустые
 * @param orderHeatmap  заказы по дню недели (1=Пн..7=Вс) × часу оформления, в timeZone
 * @param pickupHeatmap выданные заказы по дню недели × часу выдачи, в timeZone
 * @param customers     покупатели окна: новые и вернувшиеся
 */
public record PartnerOverview(LocalDate firstDay, LocalDate lastDay, String timeZone,
                              Totals current, Totals previous, List<Day> daily,
                              List<HourBucket> orderHeatmap, List<HourBucket> pickupHeatmap,
                              Customers customers) {

    /**
     * @param created          все заказы, оформленные в окне (включая ожидающие оплаты/выдачи)
     * @param completed        выданные
     * @param cancelled        отменённые покупателем (CANCELLED, CANCELLED_EARLY, CANCELLED_LATE)
     * @param partnerCancelled отменённые заведением
     * @param noShow           покупатель не пришёл
     * @param expired          не оплачены вовремя
     * @param sales            заказы с продажей (CONFIRMED/READY/COMPLETED) — знаменатель среднего чека
     * @param gmv              сумма продаж (CONFIRMED/READY/COMPLETED); null без доступа к деньгам
     * @param boxesSold        проданных боксов (сумма quantity тех же заказов)
     * @param boxesListed      выставлено боксов (сумма quantity боксов, созданных в окне)
     * @param savedFoodGrams   спасено еды по выданным заказам; 0, пока вес не передаётся
     * @param customers        уникальных покупателей с продажей в окне
     */
    public record Totals(long created, long completed, long cancelled, long partnerCancelled,
                         long noShow, long expired, long sales, BigDecimal gmv, long boxesSold, long boxesListed,
                         long savedFoodGrams, long customers) {
        public Totals withoutMoney() {
            return new Totals(created, completed, cancelled, partnerCancelled, noShow, expired, sales,
                    null, boxesSold, boxesListed, savedFoodGrams, customers);
        }
    }

    /** Точка дневного ряда; gmv = null без доступа к деньгам. */
    public record Day(LocalDate date, long created, long completed, long cancelled, long noShow,
                      BigDecimal gmv, long boxesSold) {
        public Day withoutMoney() {
            return new Day(date, created, completed, cancelled, noShow, null, boxesSold);
        }
    }

    /**
     * @param total     уникальных покупателей с продажей в окне
     * @param fresh     из них впервые купили у заведения в этом окне
     * @param returning покупали у заведения и раньше
     * @param repeat    сделали в окне два заказа и больше
     */
    public record Customers(long total, long fresh, long returning, long repeat) {}
}
