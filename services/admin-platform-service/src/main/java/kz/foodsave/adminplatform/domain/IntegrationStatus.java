package kz.foodsave.adminplatform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "integration_status", schema = "admin_platform")
public class IntegrationStatus {

    @Id
    private UUID id;

    @Column(nullable = false, length = 16)
    private String section;   // POS, PAYMENT, PUSH

    @Column(nullable = false, length = 64)
    private String name;

    @Column(nullable = false, length = 16)
    private String status = "OK";   // OK, DEGRADED, DOWN

    @Column(columnDefinition = "text")
    private String detail;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected IntegrationStatus() {}

    public IntegrationStatus(String section, String name, String status, String detail) {
        this.id = UUID.randomUUID();
        this.section = section;
        this.name = name;
        this.status = status;
        this.detail = detail;
        this.updatedAt = Instant.now();
    }

    public void update(String status, String detail) {
        this.status = status;
        this.detail = detail;
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getSection() { return section; }
    public String getName() { return name; }
    public String getStatus() { return status; }
    public String getDetail() { return detail; }
    public Instant getUpdatedAt() { return updatedAt; }
}
