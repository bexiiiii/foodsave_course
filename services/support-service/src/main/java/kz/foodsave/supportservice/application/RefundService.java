package kz.foodsave.supportservice.application;

import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import kz.foodsave.supportservice.domain.RefundDecisionType;
import kz.foodsave.supportservice.domain.RefundRequest;
import kz.foodsave.supportservice.domain.RefundRequestRepository;
import kz.foodsave.supportservice.domain.RefundStatus;
import kz.foodsave.supportservice.domain.SupportAudit;
import kz.foodsave.supportservice.domain.SupportAuditRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class RefundService {

    private static final List<RefundStatus> OPEN = List.of(
            RefundStatus.NEW, RefundStatus.UNDER_REVIEW, RefundStatus.NEEDS_INFO, RefundStatus.APPROVED);

    private final RefundRequestRepository refunds;
    private final SupportAuditRepository audit;
    private final SlaPolicy sla;
    private final EventPublisher events;

    public RefundService(RefundRequestRepository refunds, SupportAuditRepository audit,
                         SlaPolicy sla, EventPublisher events) {
        this.refunds = refunds;
        this.audit = audit;
        this.sla = sla;
        this.events = events;
    }

    @Transactional
    public RefundRequest create(UUID userId, UUID orderId, long amountCents, String reason,
                                String description, List<String> photoKeys, UUID partnerId) {
        refunds.findFirstByOrderIdAndStatusNotIn(orderId,
                        List.of(RefundStatus.REJECTED, RefundStatus.REFUNDED, RefundStatus.CLOSED))
                .ifPresent(existing -> {
                    throw new ConflictException("Refund request already open for this order");
                });
        if (photoKeys != null && photoKeys.size() > 3) {
            throw new FoodSaveException("BAD_REQUEST", "Max 3 evidence photos");
        }
        String joined = (photoKeys == null || photoKeys.isEmpty()) ? null : String.join(",", photoKeys);
        RefundRequest r = new RefundRequest(orderId, userId, partnerId, amountCents, reason,
                description, joined, sla.dueFrom(Instant.now()));
        refunds.save(r);
        events.publish(RabbitExchanges.SUPPORT_EVENTS, RabbitExchanges.Routing.REFUND_REQUESTED,
                Map.of("refundId", r.getId().toString(),
                        "orderId", orderId.toString(),
                        "userId", userId.toString(),
                        "amountCents", String.valueOf(amountCents)),
                "REFUND_REQUESTED");
        return r;
    }

    @Transactional(readOnly = true)
    public Page<RefundRequest> adminList(RefundStatus status, Pageable pageable) {
        return status != null
                ? refunds.findByStatusOrderByCreatedAtDesc(status, pageable)
                : refunds.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public Page<RefundRequest> myList(UUID userId, Pageable pageable) {
        return refunds.findByUserIdOrderByCreatedAtDesc(userId, pageable);
    }

    @Transactional(readOnly = true)
    public Page<RefundRequest> partnerList(UUID partnerId, Pageable pageable) {
        return refunds.findByPartnerIdOrderByCreatedAtDesc(partnerId, pageable);
    }

    @Transactional(readOnly = true)
    public RefundRequest get(UUID id) {
        return refunds.findById(id).orElseThrow(() -> new NotFoundException("RefundRequest", id.toString()));
    }

    @Transactional
    public RefundRequest moveToReview(UUID id, UUID adminId, String role) {
        RefundRequest r = get(id);
        r.moveToReview(adminId);
        audit.save(new SupportAudit(adminId, role, "REFUND_REVIEW", "REFUND_REQUEST", id, null));
        return r;
    }

    @Transactional
    public RefundRequest requestMoreInfo(UUID id, String comment, UUID adminId, String role) {
        RefundRequest r = get(id);
        r.requestMoreInfo(adminId, comment);
        audit.save(new SupportAudit(adminId, role, "REFUND_NEEDS_INFO", "REFUND_REQUEST", id, comment));
        return r;
    }

    /**
     * Применить решение. APPROVED → публикуем refund.approved для payment-service
     * (исполнение возврата денег + ledger REFUND_DEBIT) и опционально возврат бонусов.
     * Idempotency обеспечивается guard-ом state-machine в RefundRequest.decide().
     */
    @Transactional
    public RefundRequest decide(UUID id, RefundDecisionType type, Long approvedAmountCents,
                                boolean returnBonuses, String comment, boolean internal,
                                UUID adminId, String role) {
        RefundRequest r = get(id);
        if (type == RefundDecisionType.PARTIAL) {
            if (approvedAmountCents == null || approvedAmountCents <= 0
                    || approvedAmountCents > r.getAmountRequestedCents()) {
                throw new FoodSaveException("BAD_REQUEST",
                        "Partial amount must be > 0 and <= requested amount");
            }
        }
        r.decide(type, approvedAmountCents, returnBonuses, comment, internal, adminId);
        audit.save(new SupportAudit(adminId, role, "REFUND_DECISION_" + type, "REFUND_REQUEST", id, comment));

        if (type != RefundDecisionType.REJECT) {
            Map<String, String> payload = new HashMap<>();
            payload.put("refundId", r.getId().toString());
            payload.put("orderId", r.getOrderId().toString());
            payload.put("userId", r.getUserId().toString());
            payload.put("amountCents", String.valueOf(r.getApprovedAmountCents()));
            payload.put("returnBonuses", String.valueOf(returnBonuses));
            events.publish(RabbitExchanges.SUPPORT_EVENTS, RabbitExchanges.Routing.REFUND_APPROVED,
                    payload, "REFUND_APPROVED");
        }
        return r;
    }

    /**
     * Возврат из тикета (как в Wolt): поддержка оформляет запрос от имени покупателя
     * (reason = SUPPORT_INITIATED) и сразу фиксирует решение тем же {@link #decide},
     * что и ручка решения, — дальше refund.approved исполняет payment-service.
     * Если по заказу уже висит нерешённый запрос покупателя — решаем его, а не плодим второй.
     *
     * @param orderTotalCents сумма заказа (0 — неизвестна, тогда amountCents обязателен)
     * @param amountCents     null или ≥ суммы запроса — полный возврат, иначе частичный
     */
    @Transactional
    public RefundRequest refundBySupport(UUID userId, UUID orderId, UUID partnerId, long orderTotalCents,
                                         Long amountCents, String comment, boolean returnBonuses,
                                         UUID adminId, String role) {
        long amount = amountCents != null ? amountCents : orderTotalCents;
        if (amount <= 0) {
            throw new FoodSaveException("BAD_REQUEST", "Refund amount is required (order total unknown)");
        }
        if (orderTotalCents > 0 && amount > orderTotalCents) {
            throw new FoodSaveException("BAD_REQUEST", "Refund amount exceeds order total");
        }
        RefundRequest r = refunds.findFirstByOrderIdAndStatusNotIn(orderId,
                        List.of(RefundStatus.REJECTED, RefundStatus.REFUNDED, RefundStatus.CLOSED))
                .orElse(null);
        if (r != null && r.getStatus().isDecided()) {
            throw new ConflictException("Refund for this order is already approved");
        }
        if (r == null) {
            long requested = orderTotalCents > 0 ? orderTotalCents : amount;
            r = new RefundRequest(orderId, userId, partnerId, requested, "SUPPORT_INITIATED",
                    comment, null, sla.dueFrom(Instant.now()));
            refunds.save(r);
            audit.save(new SupportAudit(adminId, role, "REFUND_CREATE_BY_SUPPORT", "REFUND_REQUEST",
                    r.getId(), "order=" + orderId));
        }
        boolean full = amount >= r.getAmountRequestedCents();
        String decisionComment = (comment == null || comment.isBlank())
                ? "Возврат оформлен поддержкой по обращению" : comment;
        return decide(r.getId(), full ? RefundDecisionType.FULL : RefundDecisionType.PARTIAL,
                full ? null : amount, returnBonuses, decisionComment, false, adminId, role);
    }

    /** Вызывается листенером payment.refunded (или admin вручную) после исполнения возврата. */
    @Transactional
    public RefundRequest markRefunded(UUID id) {
        RefundRequest r = get(id);
        r.markRefunded();
        return r;
    }

    public boolean slaBreached(RefundRequest r, Instant now) {
        return r.isSlaBreached(now);
    }

    public long countOpen() {
        return refunds.countByStatusIn(OPEN);
    }
}
