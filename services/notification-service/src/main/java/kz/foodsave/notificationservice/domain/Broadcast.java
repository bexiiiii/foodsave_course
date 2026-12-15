package kz.foodsave.notificationservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "broadcasts", schema = "notifications")
public class Broadcast {

    public enum Status { SCHEDULED, SENDING, SENT, CANCELLED, FAILED }

    @Id
    private UUID id;

    @Column(name = "template_id", nullable = false, length = 64)
    private String templateId;

    @Column(nullable = false, length = 12)
    private String channel;

    @Column(nullable = false, length = 5)
    private String locale = "ru";

    @Column(length = 255)
    private String title;

    @Column(columnDefinition = "text")
    private String body;

    @Column(nullable = false, length = 48)
    private String audience = "EXPLICIT";

    @Column(name = "audience_param", length = 255)
    private String audienceParam;

    @Column(name = "explicit_user_ids", columnDefinition = "text")
    private String explicitUserIds;

    @Column(nullable = false, length = 16)
    private String status = Status.SCHEDULED.name();

    @Column(name = "scheduled_at", nullable = false)
    private Instant scheduledAt;

    @Column(name = "recipients_count", nullable = false)
    private int recipientsCount = 0;

    @Column(name = "sent_count", nullable = false)
    private int sentCount = 0;

    @Column(name = "failed_count", nullable = false)
    private int failedCount = 0;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "dispatched_at")
    private Instant dispatchedAt;

    /** Сколько строк этой рассылки во входящих и сколько из них прочитано (заполняет история). */
    @jakarta.persistence.Transient
    private long inboxCount;

    @jakarta.persistence.Transient
    private long readCount;

    protected Broadcast() {}

    public Broadcast(String templateId, String channel, String locale, String title, String body,
                     String audience, String audienceParam, String explicitUserIds,
                     Instant scheduledAt, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.templateId = templateId;
        this.channel = channel;
        this.locale = locale == null ? "ru" : locale;
        this.title = title;
        this.body = body;
        this.audience = audience == null ? "EXPLICIT" : audience;
        this.audienceParam = audienceParam;
        this.explicitUserIds = explicitUserIds;
        this.scheduledAt = scheduledAt;
        this.createdBy = createdBy;
        this.status = Status.SCHEDULED.name();
        this.createdAt = Instant.now();
    }

    public void markSending() { this.status = Status.SENDING.name(); }
    public void markCancelled() { this.status = Status.CANCELLED.name(); }

    public void markSent(int recipients, int sent, int failed) {
        this.status = Status.SENT.name();
        this.recipientsCount = recipients;
        this.sentCount = sent;
        this.failedCount = failed;
        this.dispatchedAt = Instant.now();
    }

    public void markFailed(String ignored) {
        this.status = Status.FAILED.name();
        this.dispatchedAt = Instant.now();
    }

    public void setReadStats(long inboxCount, long readCount) {
        this.inboxCount = inboxCount;
        this.readCount = readCount;
    }

    public long getInboxCount() { return inboxCount; }
    public long getReadCount() { return readCount; }

    public UUID getId() { return id; }
    public String getTemplateId() { return templateId; }
    public String getChannel() { return channel; }
    public String getLocale() { return locale; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public String getAudience() { return audience; }
    public String getAudienceParam() { return audienceParam; }
    public String getExplicitUserIds() { return explicitUserIds; }
    public String getStatus() { return status; }
    public Instant getScheduledAt() { return scheduledAt; }
    public int getRecipientsCount() { return recipientsCount; }
    public int getSentCount() { return sentCount; }
    public int getFailedCount() { return failedCount; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getDispatchedAt() { return dispatchedAt; }
}
