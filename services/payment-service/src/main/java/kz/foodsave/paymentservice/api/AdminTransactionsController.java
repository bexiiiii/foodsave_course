package kz.foodsave.paymentservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.paymentservice.application.PayoutService;
import kz.foodsave.paymentservice.domain.Payment;
import kz.foodsave.paymentservice.domain.Payout;
import kz.foodsave.paymentservice.domain.Repos;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Admin: журнал транзакций (screen 87) + очередь выплат (screen 92). */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Transactions & Payouts (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','FINANCE_MANAGER')")
public class AdminTransactionsController {

    private final Repos.PaymentRepo payments;
    private final PayoutService payouts;

    public AdminTransactionsController(Repos.PaymentRepo payments, PayoutService payouts) {
        this.payments = payments;
        this.payouts = payouts;
    }

    public record TxRow(UUID id, UUID orderId, UUID customerId, UUID partnerId,
                        BigDecimal amount, String status, String method, String gateway,
                        String gatewayTransactionId, Instant initiatedAt) {
        static TxRow from(Payment p) {
            return new TxRow(p.getId(), p.getOrderId(), p.getCustomerId(), p.getPartnerId(),
                    p.getAmount(), p.getStatus().name(),
                    p.getPaymentMethod() == null ? null : p.getPaymentMethod().name(),
                    p.getGateway(), p.getGatewayTransactionId(), p.getInitiatedAt());
        }
    }

    @Operation(summary = "Транзакции платформы (фильтр по статусу)")
    @GetMapping("/transactions")
    public Page<TxRow> transactions(@RequestParam(required = false) Payment.Status status,
                                    Pageable pageable) {
        Page<Payment> page = (status == null)
                ? payments.findAllByOrderByInitiatedAtDesc(pageable)
                : payments.findByStatusOrderByInitiatedAtDesc(status, pageable);
        return page.map(TxRow::from);
    }

    /**
     * Строка очереди выплат. Новые поля добавлены в конец: rejectReason,
     * bankReference, approvedBy, processedAt (решение/оплата), paidAt
     * (= processedAt для PAID, иначе null) и largeApproval — сумма выше порога,
     * одобрить может только SUPER_ADMIN со step-up.
     */
    public record PayoutRow(UUID id, UUID partnerId, BigDecimal amount, BigDecimal fee,
                            BigDecimal netAmount, String status, Instant requestedAt,
                            String rejectReason, String bankReference, UUID approvedBy,
                            Instant processedAt, Instant paidAt, boolean largeApproval) {
        static PayoutRow from(Payout p, boolean large) {
            return new PayoutRow(p.getId(), p.getPartnerId(), p.getAmount(), p.getFee(),
                    p.getNetAmount(), p.getStatus().name(), p.getRequestedAt(),
                    p.getRejectReason(), p.getBankReference(), p.getApprovedBy(),
                    p.getProcessedAt(),
                    p.getStatus() == Payout.Status.PAID ? p.getProcessedAt() : null,
                    large);
        }
    }

    @Operation(summary = "Очередь выплат (фильтр по статусу)",
            description = "Без page/size — как раньше, массив всех выплат (новые сверху). "
                    + "С page или size — страница Spring Data (content, totalElements, …), "
                    + "сортировка по умолчанию requestedAt,desc.")
    @GetMapping("/payouts")
    public Object payoutQueue(@RequestParam(required = false) Payout.Status status,
                              @RequestParam(required = false) Integer page,
                              @RequestParam(required = false) Integer size,
                              Pageable pageable) {
        if (page == null && size == null) {
            return payouts.allByStatus(status).stream().map(this::row).toList();
        }
        return payouts.pageByStatus(status, pageable).map(this::row);
    }

    private PayoutRow row(Payout p) {
        return PayoutRow.from(p, payouts.requiresLargeApproval(p));
    }
}
