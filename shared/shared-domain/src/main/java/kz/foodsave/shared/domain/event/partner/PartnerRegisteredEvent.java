package kz.foodsave.shared.domain.event.partner;

/** Заведение зарегистрировалось само и ждёт одобрения администратора. */
public record PartnerRegisteredEvent(
        String partnerId,
        String name,
        String cityId
) {}
