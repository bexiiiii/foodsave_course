package kz.foodsave.shared.domain.event.payment;

public record PaymentFailedEvent(
        String paymentId,
        String orderId,
        String reason
) {}
