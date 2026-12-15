package kz.foodsave.paymentservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "webhook_events", schema = "payments")
public class WebhookEvent {

    @Id
    private UUID id;

    @Column(nullable = false, length = 32)
    private String gateway;

    @Column(name = "external_event_id", nullable = false, length = 128)
    private String externalEventId;

    /** Сырое тело callback'а: JSON у Paylink, form-urlencoded у FreedomPay. */
    @Column(nullable = false, columnDefinition = "text")
    private String payload;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    protected WebhookEvent() {}

    public WebhookEvent(String gateway, String externalEventId, String payload) {
        this.id = UUID.randomUUID();
        this.gateway = gateway;
        this.externalEventId = externalEventId;
        this.payload = payload;
        this.receivedAt = Instant.now();
    }

    public void markProcessed() { this.processedAt = Instant.now(); }

    public UUID getId() { return id; }
    public String getExternalEventId() { return externalEventId; }
}
