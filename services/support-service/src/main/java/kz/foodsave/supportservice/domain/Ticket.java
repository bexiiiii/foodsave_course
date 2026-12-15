package kz.foodsave.supportservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tickets", schema = "support")
public class Ticket {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "order_id")
    private UUID orderId;

    @Column(nullable = false, length = 24)
    private String category = "GENERAL";

    @Column(length = 48)
    private String reason;

    @Column(nullable = false, length = 255)
    private String subject;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TicketStatus status = TicketStatus.OPEN;

    @Column(name = "assigned_admin_id")
    private UUID assignedAdminId;

    @Column(name = "sla_due_at")
    private Instant slaDueAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Column(name = "last_reply_at")
    private Instant lastReplyAt;

    /** Когда владелец (покупатель) последний раз открыл обращение. */
    @Column(name = "customer_last_seen_at")
    private Instant customerLastSeenAt;

    /** Последний видимый покупателю ответ поддержки — для отметки «прочитано» в админке. */
    @Column(name = "last_support_message_id")
    private UUID lastSupportMessageId;

    @Column(name = "last_support_message_at")
    private Instant lastSupportMessageAt;

    /** Когда покупателю ушёл автоответ «взяли в работу» (один раз на тикет). */
    @Column(name = "auto_reply_sent_at")
    private Instant autoReplySentAt;

    protected Ticket() {}

    public Ticket(UUID userId, UUID partnerId, UUID orderId, String category,
                  String reason, String subject, Instant slaDueAt) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.partnerId = partnerId;
        this.orderId = orderId;
        this.category = category == null ? "GENERAL" : category;
        this.reason = reason;
        this.subject = subject;
        this.slaDueAt = slaDueAt;
        this.status = TicketStatus.OPEN;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void changeStatus(TicketStatus next) {
        this.status = next;
        this.updatedAt = Instant.now();
    }

    public void assign(UUID adminId) {
        this.assignedAdminId = adminId;
        this.updatedAt = Instant.now();
    }

    public void touchReply(Instant when) {
        this.lastReplyAt = when;
        this.updatedAt = Instant.now();
    }

    public void markSupportMessage(UUID messageId, Instant when) {
        this.lastSupportMessageId = messageId;
        this.lastSupportMessageAt = when;
    }

    public void markSeenByCustomer(Instant when) {
        this.customerLastSeenAt = when;
    }

    public void markAutoReplySent(Instant when) {
        this.autoReplySentAt = when;
    }

    public Instant getAutoReplySentAt() { return autoReplySentAt; }
    public Instant getCustomerLastSeenAt() { return customerLastSeenAt; }
    public UUID getLastSupportMessageId() { return lastSupportMessageId; }
    public Instant getLastSupportMessageAt() { return lastSupportMessageAt; }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getPartnerId() { return partnerId; }
    public UUID getOrderId() { return orderId; }
    public String getCategory() { return category; }
    public String getReason() { return reason; }
    public String getSubject() { return subject; }
    public TicketStatus getStatus() { return status; }
    public UUID getAssignedAdminId() { return assignedAdminId; }
    public Instant getSlaDueAt() { return slaDueAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getLastReplyAt() { return lastReplyAt; }
}
