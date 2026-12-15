package kz.foodsave.paymentservice.application;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import kz.foodsave.paymentservice.domain.LedgerEntry;
import kz.foodsave.paymentservice.domain.Payout;
import kz.foodsave.paymentservice.domain.Repos;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Журнал выплаты для админки: кто, когда, что сделал, было → стало.
 *
 * <p>Источники: записи payments.audit_log (пишутся с этой версии), проводки
 * леджера по выплате и сама строка выплаты. Для выплат, решённых до появления
 * журнала, шаги восстанавливаются по полям выплаты (requested_at, approved_by,
 * processed_at) — у них source = PAYOUT, а время одобрения неизвестно (null).</p>
 */
@Service
public class PayoutHistoryService {

    /** Строка журнала. beforeData / afterData — JSON-объекты как есть (или null). */
    public record Entry(
            Instant at,
            String action,
            UUID actorUserId,
            String actorRole,
            String source,
            @com.fasterxml.jackson.annotation.JsonRawValue String beforeData,
            @com.fasterxml.jackson.annotation.JsonRawValue String afterData,
            String note
    ) {}

    private final Repos.PayoutRepo payouts;
    private final Repos.LedgerRepo ledger;

    @PersistenceContext
    private EntityManager em;

    public PayoutHistoryService(Repos.PayoutRepo payouts, Repos.LedgerRepo ledger) {
        this.payouts = payouts;
        this.ledger = ledger;
    }

    /** Новые сверху. */
    @Transactional(readOnly = true)
    public List<Entry> history(UUID payoutId) {
        Payout p = payouts.findById(payoutId)
                .orElseThrow(() -> new NotFoundException("Payout", payoutId.toString()));
        List<Entry> audit = auditOf(payoutId);
        Set<String> logged = new java.util.HashSet<>();
        audit.forEach(e -> logged.add(e.action()));

        // Хронологически: восстановленные шаги — в логическом порядке, рядом с записями журнала.
        List<Entry> out = new ArrayList<>(synthesized(p, logged));
        out.addAll(audit);
        for (LedgerEntry l : ledger.findByRelatedPayoutIdOrderByCreatedAtAsc(payoutId)) {
            Map<String, String> after = new LinkedHashMap<>();
            after.put("entryType", l.getEntryType().name());
            after.put("direction", l.getDirection().name());
            after.put("amount", plain(l.getAmount()));
            out.add(new Entry(l.getCreatedAt(), "LEDGER_" + l.getEntryType().name(), null, "SYSTEM", "LEDGER",
                    null, PayoutService.json(after), null));
        }
        // Время одобрения из полей выплаты неизвестно: ставим его сразу после запроса.
        Instant requested = p.getRequestedAt();
        out.sort(Comparator.comparing((Entry e) -> e.at() != null ? e.at() : requested.plusNanos(1)));
        java.util.Collections.reverse(out);
        return out;
    }

    private static List<Entry> synthesized(Payout p, Set<String> logged) {
        List<Entry> out = new ArrayList<>();
        if (!logged.contains("PAYOUT_REQUEST")) {
            out.add(new Entry(p.getRequestedAt(), "PAYOUT_REQUEST", p.getRequestedBy(), "PARTNER", "PAYOUT",
                    null, PayoutService.json(Map.of("status", "REQUESTED", "amount", plain(p.getAmount()))), null));
        }
        Payout.Status s = p.getStatus();
        boolean approved = s == Payout.Status.APPROVED || s == Payout.Status.PAID;
        if (approved && p.getApprovedBy() != null && !logged.contains("PAYOUT_APPROVE")) {
            out.add(new Entry(null, "PAYOUT_APPROVE", p.getApprovedBy(), "ADMIN", "PAYOUT",
                    status("REQUESTED"), status("APPROVED"), "Время одобрения не записано"));
        }
        if (s == Payout.Status.PAID && !logged.contains("PAYOUT_MARK_PAID")) {
            Map<String, String> after = new LinkedHashMap<>();
            after.put("status", "PAID");
            after.put("bankReference", p.getBankReference());
            out.add(new Entry(p.getProcessedAt(), "PAYOUT_MARK_PAID", null, "ADMIN", "PAYOUT",
                    status("APPROVED"), PayoutService.json(after), null));
        }
        if (s == Payout.Status.REJECTED && !logged.contains("PAYOUT_REJECT")) {
            Map<String, String> after = new LinkedHashMap<>();
            after.put("status", "REJECTED");
            after.put("reason", p.getRejectReason());
            out.add(new Entry(p.getProcessedAt(), "PAYOUT_REJECT", p.getApprovedBy(), "ADMIN", "PAYOUT",
                    status("REQUESTED"), PayoutService.json(after), null));
        }
        if (s == Payout.Status.FAILED && !logged.contains("PAYOUT_FAIL")) {
            Map<String, String> after = new LinkedHashMap<>();
            after.put("status", "FAILED");
            after.put("reason", p.getRejectReason());
            out.add(new Entry(p.getProcessedAt(), "PAYOUT_FAIL", null, "SYSTEM", "PAYOUT",
                    null, PayoutService.json(after), null));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Entry> auditOf(UUID payoutId) {
        List<Object[]> rows = em.createNativeQuery("""
                        SELECT a.created_at, a.action, CAST(a.actor_user_id AS varchar), a.actor_role,
                               CAST(a.before_data AS text), CAST(a.after_data AS text)
                        FROM payments.audit_log a
                        WHERE a.resource_id = :id
                        ORDER BY a.created_at""")
                .setParameter("id", payoutId)
                .getResultList();
        List<Entry> out = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            out.add(new Entry(toInstant(r[0]), (String) r[1],
                    r[2] == null ? null : UUID.fromString(r[2].toString()), (String) r[3], "AUDIT",
                    (String) r[4], (String) r[5], null));
        }
        return out;
    }

    private static String status(String s) {
        return PayoutService.json(Map.of("status", s));
    }

    private static String plain(BigDecimal v) {
        return v == null ? null : v.toPlainString();
    }

    /** timestamptz из нативного запроса: Instant, OffsetDateTime или Timestamp — смотря по версии Hibernate. */
    static Instant toInstant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof java.time.OffsetDateTime o) return o.toInstant();
        if (v instanceof java.time.ZonedDateTime z) return z.toInstant();
        if (v instanceof java.sql.Timestamp t) return t.toInstant();
        if (v instanceof java.time.LocalDateTime l) return l.toInstant(java.time.ZoneOffset.UTC);
        if (v instanceof java.util.Date d) return d.toInstant();
        return Instant.parse(v.toString());
    }
}
