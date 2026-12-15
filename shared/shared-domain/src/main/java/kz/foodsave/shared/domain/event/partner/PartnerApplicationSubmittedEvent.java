package kz.foodsave.shared.domain.event.partner;

/**
 * Заведение оставило заявку на подключение с публичной формы (без аккаунта).
 * Админка показывает её в разделе «Заявки заведений».
 */
public record PartnerApplicationSubmittedEvent(
        String applicationId,
        String name,
        String establishmentType,
        String cityName,
        String contactName,
        String phone
) {}
