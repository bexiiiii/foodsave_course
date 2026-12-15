package kz.foodsave.paymentservice.application;

import kz.foodsave.paymentservice.domain.LedgerEntry;
import kz.foodsave.paymentservice.domain.Payment;
import kz.foodsave.paymentservice.domain.Repos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Partner ledger — учёт долга платформы перед партнёром.
 *
 * <ul>
 *   <li>CREDIT при успешной оплате (с T+3 hold через {@code available_at})</li>
 *   <li>DEBIT при refund</li>
 *   <li>DEBIT при payout</li>
 * </ul>
 *
 * Идемпотентность через UNIQUE(related_order_id, entry_type) — повторный
 * вызов с тем же order/type будет no-op.
 */
@Service
public class LedgerService {

    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);

    private final Repos.LedgerRepo repo;
    private final Duration holdDuration;

    public LedgerService(Repos.LedgerRepo repo,
                         @Value("${foodsave.payment.hold-days:3}") int holdDays) {
        this.repo = repo;
        this.holdDuration = Duration.ofDays(Math.max(0, holdDays));
    }

    @Transactional
    public void creditOrderPayment(Payment p) {
        Instant availableAt = Instant.now().plus(holdDuration);
        try {
            repo.save(new LedgerEntry(
                    p.getPartnerId(),
                    LedgerEntry.Type.ORDER_CREDIT,
                    LedgerEntry.Direction.CREDIT,
                    p.getPartnerAmount(),
                    p.getOrderId(),
                    p.getId(),
                    null,
                    availableAt,
                    "Order " + p.getOrderId() + " payment success"
            ));
        } catch (DataIntegrityViolationException dup) {
            log.info("ledger ORDER_CREDIT for order {} already exists — idempotent skip", p.getOrderId());
        }
    }

    /**
     * Наличный заказ: деньги покупатель отдаёт заведению в руки целиком,
     * поэтому платформа ничего не удерживает — комиссию заведение остаётся
     * должно. Пишем её DEBIT: баланс уходит в минус ровно на сумму долга.
     */
    @Transactional
    public void debitCashCommission(Payment p) {
        if (p.getPlatformAmount() == null || p.getPlatformAmount().signum() <= 0) return;
        try {
            repo.save(new LedgerEntry(
                    p.getPartnerId(),
                    LedgerEntry.Type.FEE,
                    LedgerEntry.Direction.DEBIT,
                    p.getPlatformAmount(),
                    p.getOrderId(),
                    p.getId(),
                    null,
                    Instant.now(),
                    "Commission for cash order " + p.getOrderId()
            ));
        } catch (DataIntegrityViolationException dup) {
            log.info("ledger FEE for cash order {} already exists — idempotent skip", p.getOrderId());
        }
    }

    /**
     * Возврат по наличному заказу: заведение отдаёт деньги покупателю, значит
     * и комиссии с этого заказа нет — снимаем начисленный долг обратно.
     */
    @Transactional
    public void reverseCashCommission(Payment p, BigDecimal commissionPart) {
        if (commissionPart == null || commissionPart.signum() <= 0) return;
        // Снятие по заказу пишется один раз (уникальный индекс заказ+тип). Если комиссию уже
        // восстанавливали, второе снятие молча пропустилось бы и заведение платило бы за возврат —
        // лучше явная ошибка, которую поправят руками.
        if (reinstatedOf(p).signum() > 0) {
            throw new kz.foodsave.shared.domain.exception.ConflictException(
                    "Commission for order " + p.getOrderId() + " was reinstated before; reverse it manually");
        }
        try {
            repo.save(new LedgerEntry(
                    p.getPartnerId(),
                    LedgerEntry.Type.ADJUSTMENT,
                    LedgerEntry.Direction.CREDIT,
                    commissionPart,
                    p.getOrderId(),
                    p.getId(),
                    null,
                    Instant.now(),
                    "Commission reversal for refunded cash order " + p.getOrderId()
            ));
        } catch (DataIntegrityViolationException dup) {
            log.info("ledger ADJUSTMENT for order {} already exists — idempotent skip", p.getOrderId());
        }
    }

    /**
     * Заказ, считавшийся невыданным, выдан: снятую комиссию начисляем снова. Журнал только
     * дописывается — компенсирующая проводка FEE на сумму снятия, без заказа в related_order_id
     * (уникальный индекс (заказ, тип) уже занят первым FEE), заказ — в note. Возвращает сумму.
     */
    @Transactional
    public BigDecimal restoreCashCommission(Payment p) {
        BigDecimal reversed = repo.findByRelatedOrderId(p.getOrderId()).stream()
                .filter(e -> e.getPartnerId().equals(p.getPartnerId())
                        && e.getEntryType() == LedgerEntry.Type.ADJUSTMENT
                        && e.getDirection() == LedgerEntry.Direction.CREDIT
                        && p.getId().equals(e.getRelatedPaymentId()))
                .map(LedgerEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // Идемпотентно: вычитаем то, что уже начислили повторно по этому платежу.
        BigDecimal outstanding = reversed.subtract(reinstatedOf(p));
        if (outstanding.signum() <= 0) return BigDecimal.ZERO;
        reversed = outstanding;
        repo.save(new LedgerEntry(
                p.getPartnerId(),
                LedgerEntry.Type.FEE,
                LedgerEntry.Direction.DEBIT,
                reversed,
                null,
                p.getId(),
                null,
                Instant.now(),
                "Commission reinstated for cash order " + p.getOrderId() + " (picked up after all)"
        ));
        return reversed;
    }

    /** Сколько комиссии по платежу уже начислено повторно (FEE без заказа с этим платежом). */
    private BigDecimal reinstatedOf(Payment p) {
        return repo.findByPartnerIdOrderByCreatedAtDesc(p.getPartnerId()).stream()
                .filter(e -> e.getEntryType() == LedgerEntry.Type.FEE && e.getRelatedOrderId() == null
                        && p.getId().equals(e.getRelatedPaymentId()))
                .map(LedgerEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Transactional
    public void debitRefund(Payment p, BigDecimal amount) {
        try {
            repo.save(new LedgerEntry(
                    p.getPartnerId(),
                    LedgerEntry.Type.REFUND_DEBIT,
                    LedgerEntry.Direction.DEBIT,
                    amount,
                    p.getOrderId(),
                    p.getId(),
                    null,
                    Instant.now(),
                    "Refund for order " + p.getOrderId()
            ));
        } catch (DataIntegrityViolationException dup) {
            log.info("ledger REFUND_DEBIT for order {} already exists — idempotent skip", p.getOrderId());
        }
    }

    @Transactional
    public void debitPayout(UUID partnerId, UUID payoutId, BigDecimal amount) {
        repo.save(new LedgerEntry(
                partnerId,
                LedgerEntry.Type.PAYOUT_DEBIT,
                LedgerEntry.Direction.DEBIT,
                amount,
                null,
                null,
                payoutId,
                Instant.now(),
                "Payout " + payoutId
        ));
    }

    /** Ручная корректировка баланса партнёра (Manual Correction, screen 87). */
    @Transactional
    public LedgerEntry manualAdjustment(UUID partnerId, BigDecimal amount, boolean credit,
                                        UUID orderId, String description) {
        return repo.save(new LedgerEntry(
                partnerId,
                LedgerEntry.Type.ADJUSTMENT,
                credit ? LedgerEntry.Direction.CREDIT : LedgerEntry.Direction.DEBIT,
                amount,
                orderId,
                null,
                null,
                Instant.now(),
                description
        ));
    }

    @Transactional(readOnly = true)
    public List<LedgerEntry> entriesOf(UUID partnerId) {
        return repo.findByPartnerIdOrderByCreatedAtDesc(partnerId);
    }

    @Transactional(readOnly = true)
    public Balance balanceOf(UUID partnerId) {
        Instant now = Instant.now();
        return new Balance(
                repo.availableBalance(partnerId, now),
                repo.onHoldBalance(partnerId, now)
        );
    }

    public record Balance(BigDecimal available, BigDecimal onHold) {}
}
