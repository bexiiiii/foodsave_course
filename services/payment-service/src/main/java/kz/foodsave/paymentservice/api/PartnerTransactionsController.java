package kz.foodsave.paymentservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.paymentservice.domain.LedgerEntry;
import kz.foodsave.paymentservice.domain.Payment;
import kz.foodsave.paymentservice.domain.Repos;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Пооперационная лента заведения.
 *
 * <p>Раньше партнёру был доступен только агрегат (баланс) и выписка файлом:
 * список операций жил в {@code /api/v1/admin/transactions} и партнёрскому
 * кабинету не отдавался. Здесь та же информация, но строго по своему
 * partner_id из JWT.</p>
 */
@RestController
@RequestMapping("/api/v1/partners/me")
@Tag(name = "Payments")
public class PartnerTransactionsController {

    private static final int MAX_SIZE = 100;

    private final Repos.LedgerRepo ledger;
    private final Repos.PaymentRepo payments;

    public PartnerTransactionsController(Repos.LedgerRepo ledger, Repos.PaymentRepo payments) {
        this.ledger = ledger;
        this.payments = payments;
    }

    /**
     * Смысловые группы для кабинета при оплате на месте: продажа (FEE —
     * комиссия по заказу), снятие комиссии при отмене/возврате и оплата
     * комиссии заведением. ADJUSTMENT покрывает и то и другое, поэтому
     * фильтра по одному entry_type не хватает.
     */
    public enum Kind { SALES, CANCELLATIONS, COMMISSION_PAYMENTS }

    public record TransactionResponse(
            UUID id,
            String type,
            String direction,
            BigDecimal amount,
            UUID orderId,
            UUID paymentId,
            UUID payoutId,
            Instant availableAt,
            Instant createdAt,
            boolean onHold,
            BigDecimal orderAmount
    ) {
        static TransactionResponse from(LedgerEntry entry, BigDecimal orderAmount) {
            return new TransactionResponse(
                    entry.getId(),
                    entry.getEntryType().name(),
                    entry.getDirection().name(),
                    entry.getAmount(),
                    entry.getRelatedOrderId(),
                    entry.getRelatedPaymentId(),
                    entry.getRelatedPayoutId(),
                    entry.getAvailableAt(),
                    entry.getCreatedAt(),
                    entry.getAvailableAt() != null && entry.getAvailableAt().isAfter(Instant.now()),
                    orderAmount);
        }
    }

    @Operation(summary = "Мои транзакции: начисления, комиссии, возвраты и выплаты")
    @GetMapping("/transactions")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER')")
    public ResponseEntity<Page<TransactionResponse>> myTransactions(
            @Parameter(description = "ORDER_CREDIT | REFUND_DEBIT | PAYOUT_DEBIT | ADJUSTMENT | FEE")
            @RequestParam(required = false) String type,
            @Parameter(description = "SALES | CANCELLATIONS | COMMISSION_PAYMENTS — важнее type")
            @RequestParam(required = false) Kind kind,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {

        UUID partnerId = SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));

        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_SIZE));
        String adjustment = LedgerEntry.Type.ADJUSTMENT.name();
        Page<LedgerEntry> entries;
        if (kind == Kind.SALES) {
            entries = ledger.findByPartnerIdAndEntryTypeOrderByCreatedAtDesc(partnerId, LedgerEntry.Type.FEE.name(), pageable);
        } else if (kind == Kind.CANCELLATIONS) {
            entries = ledger.findByPartnerIdAndEntryTypeAndDirectionAndRelatedOrderIdIsNotNullOrderByCreatedAtDesc(
                    partnerId, adjustment, "C", pageable);
        } else if (kind == Kind.COMMISSION_PAYMENTS) {
            entries = ledger.findByPartnerIdAndEntryTypeAndDirectionAndRelatedOrderIdIsNullOrderByCreatedAtDesc(
                    partnerId, adjustment, "C", pageable);
        } else if (type == null || type.isBlank()) {
            entries = ledger.findByPartnerIdOrderByCreatedAtDesc(partnerId, pageable);
        } else {
            entries = ledger.findByPartnerIdAndEntryTypeOrderByCreatedAtDesc(partnerId, normalize(type), pageable);
        }

        // Сумма заказа (что покупатель заплатил на месте): в проводке FEE лежит только комиссия.
        Map<UUID, BigDecimal> amountByPayment = new HashMap<>();
        payments.findAllById(entries.getContent().stream()
                        .map(LedgerEntry::getRelatedPaymentId).filter(Objects::nonNull).distinct().toList())
                .forEach((Payment p) -> amountByPayment.put(p.getId(), p.getAmount()));

        return ResponseEntity.ok(entries.map(e -> TransactionResponse.from(e,
                e.getRelatedPaymentId() == null ? null : amountByPayment.get(e.getRelatedPaymentId()))));
    }

    /** Тип валидируем через enum, чтобы в запрос не уходила произвольная строка. */
    private static String normalize(String type) {
        try {
            return LedgerEntry.Type.valueOf(type.trim().toUpperCase()).name();
        } catch (IllegalArgumentException e) {
            throw new FoodSaveException("BAD_REQUEST", "Неизвестный тип операции: " + type);
        }
    }
}
