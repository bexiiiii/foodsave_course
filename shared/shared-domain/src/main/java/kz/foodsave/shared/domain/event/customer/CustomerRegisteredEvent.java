package kz.foodsave.shared.domain.event.customer;

/**
 * В user-service появился новый профиль покупателя (первый вход по OTP,
 * соцсети или email). Шлёт user-service после коммита, слушает
 * notification-service — пуш и запись во входящих админки.
 *
 * @param phone маскированный, полный номер в пуш на экран блокировки не уходит
 */
public record CustomerRegisteredEvent(String customerId, String foodsaveId, String firstName, String phone) {}
