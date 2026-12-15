package kz.foodsave.shared.domain.event.partner;

public record PartnerApprovedEvent(
        String partnerId,
        String foodsaveId,
        String name,
        String email,
        String locale
) {}
