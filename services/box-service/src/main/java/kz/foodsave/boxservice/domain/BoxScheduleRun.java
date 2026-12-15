package kz.foodsave.boxservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "box_schedule_runs", schema = "boxes")
public class BoxScheduleRun {

    public enum Status { SUCCESS, FAILED }

    @Id
    private UUID id;

    @Column(name = "rule_id", nullable = false)
    private UUID ruleId;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(name = "ran_at", nullable = false)
    private Instant ranAt;

    @Column(name = "created_box_id")
    private UUID createdBoxId;

    @Column(nullable = false, length = 12)
    private String status;

    @Column(columnDefinition = "text")
    private String error;

    protected BoxScheduleRun() {}

    public BoxScheduleRun(UUID ruleId, UUID partnerId, Instant ranAt, UUID createdBoxId,
                          Status status, String error) {
        this.id = UUID.randomUUID();
        this.ruleId = ruleId;
        this.partnerId = partnerId;
        this.ranAt = ranAt;
        this.createdBoxId = createdBoxId;
        this.status = status.name();
        this.error = error;
    }

    public UUID getId() { return id; }
    public UUID getRuleId() { return ruleId; }
    public UUID getPartnerId() { return partnerId; }
    public Instant getRanAt() { return ranAt; }
    public UUID getCreatedBoxId() { return createdBoxId; }
    public String getStatus() { return status; }
    public String getError() { return error; }
}
