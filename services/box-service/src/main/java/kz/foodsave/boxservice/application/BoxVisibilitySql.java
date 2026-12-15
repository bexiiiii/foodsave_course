package kz.foodsave.boxservice.application;

/**
 * SQL predicates that define whether a box is visible and can be ordered by a customer.
 *
 * <p>All timestamps are checked by PostgreSQL, not by the application host, so a stale
 * client response cannot make a box available after its pickup/expiry deadline.</p>
 *
 * <p>Проверка графика работы заведения сюда не входит. Расписание лежит в базе
 * partner-service, а у каждого сервиса своя база — подзапросы к
 * {@code partners.*} падали с {@code relation does not exist} и роняли весь
 * поиск. Закрытые заведения отсекаются отдельно, по gRPC.</p>
 */
final class BoxVisibilitySql {

    private BoxVisibilitySql() {}

    static String customerVisible(String boxAlias) {
        return " AND " + boxAlias + ".pickup_window_end > now() ";
    }
}
