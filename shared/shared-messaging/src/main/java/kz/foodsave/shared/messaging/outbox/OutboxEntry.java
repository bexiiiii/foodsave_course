package kz.foodsave.shared.messaging.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Outbox-запись. Каждый сервис, использующий outbox-паттерн, создаёт таблицу
 * <schema>.outbox с этой структурой и регистрирует репозиторий.
 *
 * Жизненный цикл:
 *   PENDING → (poller взял лок и опубликовал в Rabbit) → SENT
 *           → (попытка #1..N с backoff)               → FAILED
 *
 * Гарантия: запись попадает в БД в той же транзакции, что и бизнес-изменение.
 * Реальная публикация в Rabbit — отдельной транзакцией из @Scheduled poller'а
 * (через ShedLock/Redisson, чтобы не было дублей при N репликах).
 */
@Entity
@Table(name = "outbox")
public class OutboxEntry {

    public enum Status { PENDING, SENT, FAILED }

    @Id
    private UUID id;

    @Column(name = "exchange", nullable = false, length = 100)
    private String exchange;

    @Column(name = "routing_key", nullable = false, length = 200)
    private String routingKey;

    @Column(name = "event_type", nullable = false, length = 100)
    private String eventType;

    @Column(name = "payload", nullable = false, columnDefinition = "text")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.PENDING;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 0;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    protected OutboxEntry() {}

    public OutboxEntry(String exchange, String routingKey, String eventType, String payload) {
        this.id = UUID.randomUUID();
        this.exchange = exchange;
        this.routingKey = routingKey;
        this.eventType = eventType;
        this.payload = payload;
        this.createdAt = Instant.now();
        this.nextAttemptAt = this.createdAt;
    }

    public void markSent() {
        this.status = Status.SENT;
        this.sentAt = Instant.now();
    }

    public void markFailedRetry(String error, Instant nextAttemptAt) {
        this.lastError = error;
        this.attemptCount += 1;
        this.nextAttemptAt = nextAttemptAt;
    }

    public void markFailedFinal(String error) {
        this.status = Status.FAILED;
        this.lastError = error;
        this.attemptCount += 1;
    }

    public UUID getId() { return id; }
    public String getExchange() { return exchange; }
    public String getRoutingKey() { return routingKey; }
    public String getEventType() { return eventType; }
    public String getPayload() { return payload; }
    public Status getStatus() { return status; }
    public int getAttemptCount() { return attemptCount; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public String getLastError() { return lastError; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getSentAt() { return sentAt; }
}
