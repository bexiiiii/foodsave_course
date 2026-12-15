package kz.foodsave.paymentservice.messaging;

import kz.foodsave.paymentservice.application.PaymentService;
import kz.foodsave.paymentservice.config.RefundEventsTopology;
import kz.foodsave.paymentservice.domain.Payment;
import kz.foodsave.paymentservice.domain.Repos;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.domain.exception.ConflictException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Исполняет одобренный возврат: support-service публикует refund.approved →
 * находим payment по orderId → refund (gateway + ledger REFUND_DEBIT).
 * Идемпотентность: повторная доставка → payment уже REFUNDED → ConflictException ловим и ack.
 */
@Component
public class RefundApprovedListener {

    private static final Logger log = LoggerFactory.getLogger(RefundApprovedListener.class);
    private static final BigDecimal CENTS = new BigDecimal("100");

    private final PaymentService payments;
    private final Repos.PaymentRepo paymentRepo;

    public RefundApprovedListener(PaymentService payments, Repos.PaymentRepo paymentRepo) {
        this.payments = payments;
        this.paymentRepo = paymentRepo;
    }

    @RabbitListener(queues = RefundEventsTopology.Q_REFUND_APPROVED)
    public void onRefundApproved(FoodSaveEvent<Object> envelope) {
        if (!(envelope.payload() instanceof Map<?, ?> payload)) {
            log.warn("refund.approved payload not a map, eventId={}", envelope.eventId());
            return;
        }
        String orderIdStr = str(payload.get("orderId"));
        String amountStr = str(payload.get("amountCents"));
        String refundId = str(payload.get("refundId"));
        if (orderIdStr == null || amountStr == null) {
            log.warn("refund.approved missing orderId/amountCents: {}", payload);
            return;
        }

        UUID orderId = UUID.fromString(orderIdStr);
        long amountCents = Long.parseLong(amountStr);
        if (amountCents <= 0) {
            log.info("refund.approved with non-positive amount for order {} — skip", orderId);
            return;
        }
        BigDecimal amount = new BigDecimal(amountCents).divide(CENTS);

        List<Payment> list = paymentRepo.findByOrderIdOrderByInitiatedAtDesc(orderId);
        Payment target = list.stream()
                .filter(p -> p.getStatus() == Payment.Status.SUCCESS)
                .findFirst()
                .orElse(null);
        if (target == null) {
            log.warn("refund.approved: no SUCCESS payment for order {} (refundId={})", orderId, refundId);
            return;
        }

        try {
            PaymentService.RefundOutcome out = payments.refund(target.getId(), amount,
                    "Refund approved " + (refundId == null ? "" : refundId));
            log.info("refund executed payment={} ledgerDebit={} (order={})",
                    out.paymentId(), out.partnerLedgerDebit(), orderId);
        } catch (ConflictException e) {
            // уже возвращён / не в статусе SUCCESS — идемпотентный no-op
            log.info("refund.approved idempotent skip for order {}: {}", orderId, e.getMessage());
        }
    }

    private static String str(Object o) { return o == null ? null : o.toString(); }
}
