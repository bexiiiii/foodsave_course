package kz.foodsave.paymentservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class Repos {
    private Repos() {}

    public interface PaymentRepo extends JpaRepository<Payment, UUID> {
        List<Payment> findByOrderIdOrderByInitiatedAtDesc(UUID orderId);

        /** Строка платежа под блокировкой: возвраты одного платежа идут строго по очереди. */
        @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
        @org.springframework.data.jpa.repository.Query("select p from Payment p where p.id = :id")
        Optional<Payment> findByIdForUpdate(@org.springframework.data.repository.query.Param("id") UUID id);
        Optional<Payment> findByGatewayAndGatewayTransactionId(String gateway, String txId);
        org.springframework.data.domain.Page<Payment> findAllByOrderByInitiatedAtDesc(
                org.springframework.data.domain.Pageable pageable);
        org.springframework.data.domain.Page<Payment> findByStatusOrderByInitiatedAtDesc(
                Payment.Status status, org.springframework.data.domain.Pageable pageable);

        /**
         * Платежи, по которым провайдер так и не отчитался: покупателя увели
         * оплачивать, а результата нет. Верхняя граница по времени нужна,
         * чтобы не опрашивать вечно давно брошенные попытки.
         */
        List<Payment> findByStatusAndInitiatedAtBetween(
                Payment.Status status, java.time.Instant from, java.time.Instant to);
    }

    public interface LedgerRepo extends JpaRepository<LedgerEntry, UUID> {
        List<LedgerEntry> findByPartnerIdOrderByCreatedAtDesc(UUID partnerId);

        /** Проводки по выплате (PAYOUT_DEBIT при «выплачено») — для журнала выплаты. */
        List<LedgerEntry> findByRelatedPayoutIdOrderByCreatedAtAsc(UUID relatedPayoutId);

        /** Лента операций заведения для партнёрского кабинета. */
        org.springframework.data.domain.Page<LedgerEntry> findByPartnerIdOrderByCreatedAtDesc(
                UUID partnerId, org.springframework.data.domain.Pageable pageable);

        org.springframework.data.domain.Page<LedgerEntry> findByPartnerIdAndEntryTypeOrderByCreatedAtDesc(
                UUID partnerId, String entryType, org.springframework.data.domain.Pageable pageable);

        /** Оплаты комиссии заведением: ADJUSTMENT-кредит без заказа. */
        org.springframework.data.domain.Page<LedgerEntry> findByPartnerIdAndEntryTypeAndDirectionAndRelatedOrderIdIsNullOrderByCreatedAtDesc(
                UUID partnerId, String entryType, String direction, org.springframework.data.domain.Pageable pageable);

        /** Снятие комиссии при возврате/отмене: ADJUSTMENT-кредит по заказу. */
        org.springframework.data.domain.Page<LedgerEntry> findByPartnerIdAndEntryTypeAndDirectionAndRelatedOrderIdIsNotNullOrderByCreatedAtDesc(
                UUID partnerId, String entryType, String direction, org.springframework.data.domain.Pageable pageable);

        /** Сумма CREDIT - сумма DEBIT (всё что available <= now). */
        @Query("""
                SELECT COALESCE(SUM(CASE WHEN l.direction = 'C' THEN l.amount ELSE -l.amount END), 0)
                FROM LedgerEntry l
                WHERE l.partnerId = :partnerId AND l.availableAt <= :now
                """)
        BigDecimal availableBalance(@Param("partnerId") UUID partnerId, @Param("now") Instant now);

        /** Сумма CREDIT, у которых availableAt > now (T+3 hold). */
        @Query("""
                SELECT COALESCE(SUM(l.amount), 0)
                FROM LedgerEntry l
                WHERE l.partnerId = :partnerId
                  AND l.direction = 'C'
                  AND l.availableAt > :now
                """)
        BigDecimal onHoldBalance(@Param("partnerId") UUID partnerId, @Param("now") Instant now);

        /**
         * Долг заведения по комиссии: FEE начисляется по наличным заказам,
         * ADJUSTMENT-кредит гасит его (возврат заказа или принятая оплата).
         */
        @Query("""
                SELECT COALESCE(SUM(CASE
                         WHEN l.entryType = 'FEE' THEN l.amount
                         WHEN l.entryType = 'ADJUSTMENT' AND l.direction = 'C' THEN -l.amount
                         ELSE 0 END), 0)
                FROM LedgerEntry l
                WHERE l.partnerId = :partnerId
                """)
        BigDecimal commissionOwed(@Param("partnerId") UUID partnerId);

        /** Проводки по заказу — чтобы посчитать, сколько комиссии по нему сняли. */
        List<LedgerEntry> findByRelatedOrderId(UUID relatedOrderId);

        /** То же самое сразу по всем заведениям — для админки. */
        @Query("""
                SELECT l.partnerId, COALESCE(SUM(CASE
                         WHEN l.entryType = 'FEE' THEN l.amount
                         WHEN l.entryType = 'ADJUSTMENT' AND l.direction = 'C' THEN -l.amount
                         ELSE 0 END), 0)
                FROM LedgerEntry l
                GROUP BY l.partnerId
                """)
        List<Object[]> commissionOwedByPartner();

        /** Комиссия, начисленная за период — чтобы показать «за сегодня/за месяц». */
        @Query("""
                SELECT COALESCE(SUM(l.amount), 0)
                FROM LedgerEntry l
                WHERE l.partnerId = :partnerId
                  AND l.entryType = 'FEE'
                  AND l.createdAt >= :from
                """)
        BigDecimal commissionAccruedSince(@Param("partnerId") UUID partnerId, @Param("from") Instant from);
    }

    public interface PayoutAccountRepo extends JpaRepository<PayoutAccount, UUID> {
        Optional<PayoutAccount> findByPartnerId(UUID partnerId);
    }

    public interface PayoutRepo extends JpaRepository<Payout, UUID> {
        List<Payout> findByPartnerIdOrderByRequestedAtDesc(UUID partnerId);

        List<Payout> findByStatus(Payout.Status status, org.springframework.data.domain.Sort sort);

        org.springframework.data.domain.Page<Payout> findByStatus(Payout.Status status,
                                                                  org.springframework.data.domain.Pageable pageable);

        /** Под блокировкой: два «оплачено»/«одобрить» одновременно не проведут выплату дважды. */
        @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
        @Query("select p from Payout p where p.id = :id")
        Optional<Payout> findByIdForUpdate(@Param("id") UUID id);

        @Query("""
                SELECT p FROM Payout p
                WHERE p.partnerId = :partnerId
                  AND p.status IN (kz.foodsave.paymentservice.domain.Payout$Status.REQUESTED,
                                   kz.foodsave.paymentservice.domain.Payout$Status.APPROVED)
                """)
        Optional<Payout> findActive(@Param("partnerId") UUID partnerId);
    }

    public interface WebhookEventRepo extends JpaRepository<WebhookEvent, UUID> {
        Optional<WebhookEvent> findByGatewayAndExternalEventId(String gateway, String externalEventId);
    }

    public interface SavedCardRepo extends JpaRepository<SavedCard, UUID> {
        List<SavedCard> findByUserIdAndActiveTrueOrderByIsDefaultDescCreatedAtDesc(UUID userId);
        Optional<SavedCard> findByIdAndUserId(UUID id, UUID userId);
        Optional<SavedCard> findByUserIdAndProviderToken(UUID userId, String token);
    }
}
