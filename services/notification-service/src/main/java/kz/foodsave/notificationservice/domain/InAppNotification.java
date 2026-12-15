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
@Table(name = "in_app_notifications", schema = "notifications")
public class InAppNotification {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "template_id", length = 64)
    private String templateId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Channel channel;

    @Column(length = 500)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String body;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "read_at")
    private Instant readAt;

    /** Экран, который открыть по нажатию: foodsave://orders/{id}, foodsave://box/{id}. */
    @Column(name = "deep_link", length = 255)
    private String deepLink;

    /** CUSTOMER — приложение покупателя, PARTNER_PRO — FoodSave Partner. */
    @Column(name = "app_context", nullable = false, length = 16)
    private String appContext = "CUSTOMER";

    /** Из какой рассылки строка — для «Прочитали N из M». Пусто — одиночное уведомление. */
    @Column(name = "broadcast_id")
    private UUID broadcastId;

    protected InAppNotification() {}

    /**
     * Строка с заранее известным id: ответ поддержки кладётся во входящие под
     * id своего сообщения, чтобы админка по нему видела «прочитано», а
     * повторная доставка события не создавала дубль.
     */
    public static InAppNotification withId(UUID id, UUID userId, String templateId, Channel channel,
                                           String title, String body, String deepLink, String appContext) {
        InAppNotification n = new InAppNotification(userId, templateId, channel, title, body, deepLink, appContext);
        if (id != null) n.id = id;
        return n;
    }

    public InAppNotification(UUID userId, String templateId, Channel channel, String title, String body) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.templateId = templateId;
        this.channel = channel;
        this.title = title;
        this.body = body;
        this.createdAt = Instant.now();
    }

    public InAppNotification(UUID userId, String templateId, Channel channel, String title, String body,
                             String deepLink) {
        this(userId, templateId, channel, title, body);
        this.deepLink = deepLink;
    }

    public InAppNotification(UUID userId, String templateId, Channel channel, String title, String body,
                             String deepLink, String appContext) {
        this(userId, templateId, channel, title, body, deepLink);
        if (appContext != null && !appContext.isBlank()) this.appContext = appContext;
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getTemplateId() { return templateId; }
    public Channel getChannel() { return channel; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getReadAt() { return readAt; }
    public String getDeepLink() { return deepLink; }
    public String getAppContext() { return appContext; }
    public UUID getBroadcastId() { return broadcastId; }
    public void markRead() { if (readAt == null) readAt = Instant.now(); }
}
