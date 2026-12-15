package kz.foodsave.notificationservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "delivery_log", schema = "notifications")
public class DeliveryLog {

    /** SKIPPED — тип выключен в настройках платформы, ничего не отправляли. */
    public enum Status { SENT, FAILED, SKIPPED }

    @Id
    private UUID id;

    @Column(name = "user_id")
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Channel channel;

    @Column(name = "template_id", length = 64)
    private String templateId;

    @Column(length = 500)
    private String target;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status;

    @Column(name = "provider_msg_id", length = 255)
    private String providerMsgId;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "sent_at", nullable = false)
    private Instant sentAt;

    /** Строка во входящих, к которой относится пуш; её же приложение присылает в событии открытия. */
    @Column(name = "notification_id")
    private UUID notificationId;

    /** Кампания: тип маркетингового пуша (peak_lunch, favorite_restocked…) или broadcast_&lt;id&gt;. */
    @Column(name = "campaign_id", length = 96)
    private String campaignId;

    @Column(name = "broadcast_id")
    private UUID broadcastId;

    protected DeliveryLog() {}

    public DeliveryLog(UUID userId, Channel channel, String templateId, String target,
                       Status status, String providerMsgId, String errorMessage) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.channel = channel;
        this.templateId = templateId;
        this.target = truncate(target, 500);
        this.status = status;
        this.providerMsgId = providerMsgId;
        this.errorMessage = errorMessage;
        this.sentAt = Instant.now();
    }

    /** К чему относится доставка — для отчёта «отправлено → открыто → заказ». */
    public DeliveryLog attributed(UUID notificationId, String campaignId, UUID broadcastId) {
        this.notificationId = notificationId;
        this.campaignId = truncate(campaignId, 96);
        this.broadcastId = broadcastId;
        return this;
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public Channel getChannel() { return channel; }
    public String getTemplateId() { return templateId; }
    public String getTarget() { return target; }
    public Status getStatus() { return status; }
    public String getProviderMsgId() { return providerMsgId; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getSentAt() { return sentAt; }
    public UUID getNotificationId() { return notificationId; }
    public String getCampaignId() { return campaignId; }
    public UUID getBroadcastId() { return broadcastId; }
}
