package kz.foodsave.paymentservice.application;

import kz.foodsave.paymentservice.domain.Payout;
import kz.foodsave.paymentservice.domain.PayoutAccount;
import kz.foodsave.paymentservice.domain.Repos;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
public class PayoutService {

    private static final Logger log = LoggerFactory.getLogger(PayoutService.class);

    private final Repos.PayoutRepo payouts;
    private final Repos.PayoutAccountRepo accounts;
    private final LedgerService ledger;
    private final BigDecimal minAmount;
    private final BigDecimal bankFee;
    private final BigDecimal largeThreshold;

    public PayoutService(Repos.PayoutRepo payouts,
                         Repos.PayoutAccountRepo accounts,
                         LedgerService ledger,
                         @Value("${foodsave.payouts.min-amount-kzt:5000}") BigDecimal minAmount,
                         @Value("${foodsave.payouts.bank-fee-kzt:250}") BigDecimal bankFee,
                         @Value("${foodsave.payouts.large-threshold-kzt:500000}") BigDecimal largeThreshold) {
        this.payouts = payouts;
        this.accounts = accounts;
        this.ledger = ledger;
        this.minAmount = minAmount;
        this.bankFee = bankFee;
        this.largeThreshold = largeThreshold;
    }

    public BigDecimal getLargeThreshold() { return largeThreshold; }

    /** Необязателен: без Rabbit (тесты) выплаты работают, просто без уведомлений. */
    private kz.foodsave.shared.messaging.EventPublisher events;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEvents(kz.foodsave.shared.messaging.EventPublisher events) { this.events = events; }

    /**
     * payout.requested — во «Входящие» админки; payout.status.changed — пуш
     * заведению. Публикуем после коммита, чтобы не сообщить об откатившемся.
     */
    private void publish(String routing, Payout p, String reason) {
        if (events == null) return;
        java.util.Map<String, String> payload = new java.util.HashMap<>();
        payload.put("payoutId", p.getId().toString());
        payload.put("partnerId", p.getPartnerId().toString());
        payload.put("amount", p.getAmount() == null ? "" : p.getAmount().toPlainString());
        payload.put("status", p.getStatus() == null ? "" : p.getStatus().name());
        if (reason != null) payload.put("reason", reason);
        Runnable run = () -> {
            try {
                events.publish(kz.foodsave.shared.messaging.RabbitExchanges.PAYMENT_EVENTS, routing, payload,
                        routing.equals(kz.foodsave.shared.messaging.RabbitExchanges.Routing.PAYOUT_REQUESTED)
                                ? "PAYOUT_REQUESTED" : "PAYOUT_STATUS_CHANGED");
            } catch (Exception e) {
                log.warn("publish {} for payout {} failed: {}", routing, p.getId(), e.getMessage());
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { run.run(); }
                    });
        } else {
            run.run();
        }
    }

    private void statusChanged(Payout p, String reason) {
        publish(kz.foodsave.shared.messaging.RabbitExchanges.Routing.PAYOUT_STATUS_CHANGED, p, reason);
    }

    /** Необязателен по той же причине, что и events: unit-тесты собирают сервис без JPA. */
    private kz.foodsave.shared.domain.audit.AuditLogRepository auditLog;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAuditLog(kz.foodsave.shared.domain.audit.AuditLogRepository auditLog) { this.auditLog = auditLog; }

    /**
     * Запись в журнал выплаты: кто, что сделал, статус до и после.
     * Пишется в той же транзакции, что и само действие.
     */
    private void audit(String action, String role, UUID actor, Payout p, Payout.Status before,
                       java.util.Map<String, String> extra) {
        if (auditLog == null) return;
        if (actor == null) {
            actor = kz.foodsave.shared.security.SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        }
        java.util.Map<String, String> after = new java.util.LinkedHashMap<>();
        after.put("status", p.getStatus() == null ? null : p.getStatus().name());
        if (extra != null) after.putAll(extra);
        auditLog.save(new kz.foodsave.shared.domain.audit.AuditLog(
                actor, role, action, "Payout", p.getId(),
                before == null ? null : json(java.util.Map.of("status", before.name())),
                json(after), null, null, true));
    }

    /** Плоский JSON со строковыми значениями; строки экранируются (причина отказа — свободный текст). */
    static String json(java.util.Map<String, String> fields) {
        StringBuilder out = new StringBuilder("{");
        boolean first = true;
        for (var e : fields.entrySet()) {
            if (!first) out.append(',');
            first = false;
            quote(out, e.getKey());
            out.append(':');
            if (e.getValue() == null) out.append("null");
            else quote(out, e.getValue());
        }
        return out.append('}').toString();
    }

    private static void quote(StringBuilder out, String s) {
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        out.append('"');
    }

    @Transactional(readOnly = true)
    public LedgerService.Balance balance(UUID partnerId) {
        return ledger.balanceOf(partnerId);
    }

    /** Текущие реквизиты заведения. {@code null} — счёт ещё не заводили. */
    @Transactional(readOnly = true)
    public PayoutAccount accountOf(UUID partnerId) {
        return accounts.findByPartnerId(partnerId).orElse(null);
    }

    @Transactional
    public PayoutAccount upsertAccount(UUID partnerId, String bankName, String iban, String bin, String beneficiary) {
        PayoutAccount existing = accounts.findByPartnerId(partnerId).orElse(null);
        if (existing == null) {
            return accounts.save(new PayoutAccount(partnerId, bankName, iban, bin, beneficiary));
        }
        existing.update(bankName, iban, bin, beneficiary);
        return existing;
    }

    @Transactional
    public PayoutAccount verifyAccount(UUID partnerId, UUID adminId) {
        PayoutAccount acc = accounts.findByPartnerId(partnerId)
                .orElseThrow(() -> new NotFoundException("PayoutAccount", partnerId.toString()));
        acc.verify(adminId);
        return acc;
    }

    /**
     * Партнёр запрашивает выплату всей доступной суммы.
     * Проверки:
     *   1. Verified payout_account существует
     *   2. Нет активного payout (REQUESTED / APPROVED)
     *   3. Available balance >= min amount
     */
    @Transactional
    public Payout request(UUID partnerId, UUID requestedBy) {
        PayoutAccount acc = accounts.findByPartnerId(partnerId)
                .orElseThrow(() -> new NotFoundException("PayoutAccount", partnerId.toString()));
        if (!acc.isVerified()) {
            throw new ConflictException("Payout account not verified by admin");
        }
        payouts.findActive(partnerId).ifPresent(p -> {
            throw new ConflictException("Active payout already exists (status=" + p.getStatus() + ")");
        });

        LedgerService.Balance b = ledger.balanceOf(partnerId);
        if (b.available().compareTo(minAmount) < 0) {
            throw new ConflictException("Available balance (" + b.available() + ") is below minimum " + minAmount);
        }
        Payout p = payouts.save(new Payout(partnerId, b.available(), bankFee, acc.getId(), requestedBy));
        audit("PAYOUT_REQUEST", "PARTNER", requestedBy, p, null,
                java.util.Map.of("amount", p.getAmount().toPlainString()));
        publish(kz.foodsave.shared.messaging.RabbitExchanges.Routing.PAYOUT_REQUESTED, p, null);
        return p;
    }

    @Transactional
    public Payout approve(UUID payoutId, UUID adminId) {
        Payout p = payouts.findByIdForUpdate(payoutId)
                .orElseThrow(() -> new NotFoundException("Payout", payoutId.toString()));
        Payout.Status before = p.getStatus();
        p.approve(adminId);
        audit("PAYOUT_APPROVE", "ADMIN", adminId, p, before, null);
        statusChanged(p, null);
        return p;
    }

    /** Массовое одобрение без права на крупные выплаты — крупные уходят в skipped. */
    @Transactional
    public BulkResult bulkApprove(java.util.List<UUID> payoutIds, UUID adminId) {
        return bulkApprove(payoutIds, adminId, LargeApproval.NOT_SUPER_ADMIN);
    }

    /**
     * Массовое одобрение выплат (screen 92).
     *
     * <p>Правило одиночного одобрения действует и здесь: сумма выше порога
     * требует SUPER_ADMIN и step-up. Если у вызывающего этого нет, такие
     * выплаты не одобряются, а возвращаются в {@code skipped} с причиной —
     * остальные проходят. Каждая выплата берётся под блокировкой, как при
     * одиночном одобрении.</p>
     *
     * @param large есть ли у вызывающего право на крупные выплаты (решает контроллер)
     */
    @Transactional
    public BulkResult bulkApprove(java.util.List<UUID> payoutIds, UUID adminId, LargeApproval large) {
        int approved = 0;
        BigDecimal total = BigDecimal.ZERO;
        List<Skipped> skipped = new java.util.ArrayList<>();
        for (UUID id : new java.util.LinkedHashSet<>(payoutIds)) {
            if (id == null) continue;
            Payout p = payouts.findByIdForUpdate(id).orElse(null);
            if (p == null) {
                skipped.add(new Skipped(id, null, SKIP_NOT_FOUND, "Выплата не найдена"));
                continue;
            }
            if (requiresLargeApproval(p) && large != LargeApproval.ALLOWED) {
                skipped.add(large == LargeApproval.STEP_UP_REQUIRED
                        ? new Skipped(id, p.getAmount(), SKIP_STEP_UP_REQUIRED,
                                "Сумма выше " + largeThreshold.toPlainString()
                                        + " ₸: нужно подтверждение step-up (PAYOUT_APPROVE_LARGE)")
                        : new Skipped(id, p.getAmount(), SKIP_LARGE_REQUIRES_SUPER_ADMIN,
                                "Сумма выше " + largeThreshold.toPlainString()
                                        + " ₸: одобрить может только SUPER_ADMIN"));
                continue;
            }
            Payout.Status before = p.getStatus();
            try {
                p.approve(adminId);
            } catch (IllegalStateException e) {
                log.warn("bulk approve skip payout {}: {}", id, e.getMessage());
                skipped.add(new Skipped(id, p.getAmount(), SKIP_INVALID_STATUS,
                        "Выплата в статусе " + p.getStatus() + ", одобрить можно только REQUESTED"));
                continue;
            }
            audit("PAYOUT_APPROVE", "ADMIN", adminId, p, before, java.util.Map.of("bulk", "true"));
            statusChanged(p, null);
            approved++;
            total = total.add(p.getAmount());
        }
        return new BulkResult(approved, total, skipped);
    }

    public static final String SKIP_NOT_FOUND = "NOT_FOUND";
    public static final String SKIP_INVALID_STATUS = "INVALID_STATUS";
    public static final String SKIP_LARGE_REQUIRES_SUPER_ADMIN = "LARGE_REQUIRES_SUPER_ADMIN";
    public static final String SKIP_STEP_UP_REQUIRED = "STEP_UP_REQUIRED";

    /** Право вызывающего на выплаты выше порога. */
    public enum LargeApproval { ALLOWED, NOT_SUPER_ADMIN, STEP_UP_REQUIRED }

    /** Пропущенная выплата: reason — машинный код, message — для человека. */
    public record Skipped(UUID payoutId, BigDecimal amount, String reason, String message) {}

    /** approved и totalAmount — как раньше; skipped — новое поле. */
    public record BulkResult(int approved, BigDecimal totalAmount, List<Skipped> skipped) {
        public BulkResult(int approved, BigDecimal totalAmount) {
            this(approved, totalAmount, List.of());
        }
    }

    @Transactional(readOnly = true)
    public List<Payout> allByStatus(Payout.Status status) {
        org.springframework.data.domain.Sort sort = org.springframework.data.domain.Sort.by(
                org.springframework.data.domain.Sort.Direction.DESC, "requestedAt");
        return status == null ? payouts.findAll(sort) : payouts.findByStatus(status, sort);
    }

    /** Очередь выплат постранично, на стороне БД. Без sort — новые сверху. */
    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<Payout> pageByStatus(Payout.Status status,
                                                                     org.springframework.data.domain.Pageable pageable) {
        org.springframework.data.domain.Pageable paging = pageable.getSort().isSorted() ? pageable
                : org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                        org.springframework.data.domain.Sort.by(
                                org.springframework.data.domain.Sort.Direction.DESC, "requestedAt"));
        return status == null ? payouts.findAll(paging) : payouts.findByStatus(status, paging);
    }

    @Transactional
    public Payout reject(UUID payoutId, UUID adminId, String reason) {
        Payout p = payouts.findByIdForUpdate(payoutId)
                .orElseThrow(() -> new NotFoundException("Payout", payoutId.toString()));
        Payout.Status before = p.getStatus();
        p.reject(adminId, reason);
        java.util.Map<String, String> extra = new java.util.HashMap<>();
        extra.put("reason", reason);
        audit("PAYOUT_REJECT", "ADMIN", adminId, p, before, extra);
        statusChanged(p, reason);
        return p;
    }

    /** Admin / scheduled task помечает выплату как PAID — DEBIT в ledger. */
    @Transactional
    public Payout markPaid(UUID payoutId, String bankReference) {
        Payout p = payouts.findByIdForUpdate(payoutId)
                .orElseThrow(() -> new NotFoundException("Payout", payoutId.toString()));
        Payout.Status before = p.getStatus();
        p.markPaid(bankReference);
        ledger.debitPayout(p.getPartnerId(), p.getId(), p.getAmount());
        java.util.Map<String, String> extra = new java.util.HashMap<>();
        extra.put("bankReference", bankReference);
        audit("PAYOUT_MARK_PAID", "ADMIN", null, p, before, extra);
        log.info("payout {} PAID partner={} amount={} ref={}",
                p.getId(), p.getPartnerId(), p.getAmount(), bankReference);
        statusChanged(p, null);
        return p;
    }

    @Transactional(readOnly = true)
    public List<Payout> myPayouts(UUID partnerId) {
        return payouts.findByPartnerIdOrderByRequestedAtDesc(partnerId);
    }

    @Transactional(readOnly = true)
    public Payout byId(UUID payoutId) {
        return payouts.findById(payoutId)
                .orElseThrow(() -> new NotFoundException("Payout", payoutId.toString()));
    }

    /** Требуется ли SUPER_ADMIN + step-up для approval. */
    public boolean requiresLargeApproval(Payout p) {
        return p.getAmount().compareTo(largeThreshold) > 0;
    }
}
