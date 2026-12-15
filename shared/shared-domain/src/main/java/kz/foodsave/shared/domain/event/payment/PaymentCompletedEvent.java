package kz.foodsave.shared.domain.event.payment;

import java.math.BigDecimal;

public record PaymentCompletedEvent(
        String paymentId,
        String orderId,
        BigDecimal amount,
        BigDecimal partnerAmount,
        BigDecimal platformAmount
) {}
