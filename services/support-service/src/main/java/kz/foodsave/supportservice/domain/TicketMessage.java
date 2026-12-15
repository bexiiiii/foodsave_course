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
@Table(name = "ticket_messages", schema = "support")
public class TicketMessage {

    @Id
    private UUID id;

    @Column(name = "ticket_id", nullable = false)
    private UUID ticketId;

    @Enumerated(EnumType.STRING)
    @Column(name = "author_type", nullable = false, length = 12)
    private MessageAuthorType authorType;

    @Column(name = "author_id")
    private UUID authorId;

    @Column(nullable = false, columnDefinition = "text")
    private String body;

    @Column(nullable = false)
    private boolean internal = false;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected TicketMessage() {}

    public TicketMessage(UUID ticketId, MessageAuthorType authorType, UUID authorId,
                         String body, boolean internal) {
        this.id = UUID.randomUUID();
        this.ticketId = ticketId;
        this.authorType = authorType;
        this.authorId = authorId;
        this.body = body;
        this.internal = internal;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getTicketId() { return ticketId; }
    public MessageAuthorType getAuthorType() { return authorType; }
    public UUID getAuthorId() { return authorId; }
    public String getBody() { return body; }
    public boolean isInternal() { return internal; }
    public Instant getCreatedAt() { return createdAt; }
}
