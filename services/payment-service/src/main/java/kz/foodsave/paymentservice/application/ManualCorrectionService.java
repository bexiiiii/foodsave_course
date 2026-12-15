package kz.foodsave.paymentservice.application;

import kz.foodsave.paymentservice.domain.FinanceRepos.ManualAdjustmentRepo;
import kz.foodsave.paymentservice.domain.LedgerEntry;
import kz.foodsave.paymentservice.domain.ManualAdjustment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Ручные финансовые корректировки баланса партнёра (Manual Correction, screen 87). */
@Service
@Transactional
public class ManualCorrectionService {

    private final LedgerService ledger;
    private final ManualAdjustmentRepo adjustments;

    public ManualCorrectionService(LedgerService ledger, ManualAdjustmentRepo adjustments) {
        this.ledger = ledger;
        this.adjustments = adjustments;
    }

    private kz.foodsave.shared.domain.audit.AuditLogRepository auditLog;

    /** Журнал необязателен: в тестах без JPA его нет. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAuditLog(kz.foodsave.shared.domain.audit.AuditLogRepository auditLog) { this.auditLog = auditLog; }

    public ManualAdjustment apply(UUID partnerId, UUID orderId, BigDecimal amount,
                                  boolean credit, String reason, UUID adminId) {
        LedgerEntry entry = ledger.manualAdjustment(partnerId, amount, credit, orderId,
                "Manual correction: " + reason);
        ManualAdjustment saved = adjustments.save(new ManualAdjustment(partnerId, orderId, amount,
                credit ? "C" : "D", reason, entry.getId(), adminId));
        if (auditLog != null) {
            // Оплата комиссии — кредит без заказа (см. AdminFinanceController.settleCommission).
            String action = credit && orderId == null ? "COMMISSION_PAYMENT_RECEIVED" : "MANUAL_CORRECTION";
            java.util.Map<String, String> after = new java.util.LinkedHashMap<>();
            after.put("amount", amount.toPlainString());
            after.put("direction", credit ? "credit" : "debit");
            if (orderId != null) after.put("orderId", orderId.toString());
            after.put("reason", reason);
            auditLog.save(new kz.foodsave.shared.domain.audit.AuditLog(
                    adminId, "ADMIN", action, "Partner", partnerId, null,
                    PayoutService.json(after), null, null, true));
        }
        return saved;
    }

    @Transactional(readOnly = true)
    public List<ManualAdjustment> byPartner(UUID partnerId) {
        return adjustments.findByPartnerIdOrderByCreatedAtDesc(partnerId);
    }
}
