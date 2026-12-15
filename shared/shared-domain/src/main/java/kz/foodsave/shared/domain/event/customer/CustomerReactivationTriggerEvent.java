package kz.foodsave.shared.domain.event.customer;

/**
 * Покупатель дозрел до retention-пуша: не покупал 7 дней после первого
 * заказа, или не появлялся 30 дней. Считает analytics-service (там же
 * order_facts), шлёт notification-service — иначе пришлось бы тянуть
 * заказы в уведомления по gRPC ради ежедневного пакетного джоба.
 *
 * @param trigger DAY7_NO_REPEAT / DAY30_DORMANT
 */
public record CustomerReactivationTriggerEvent(String customerId, String trigger, String lastOrderAt) {}
