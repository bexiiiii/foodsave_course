package kz.foodsave.adminplatform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "device_links", schema = "admin_platform")
public class DeviceLink {

    @Id
    private UUID id;

    @Column(name = "device_id", nullable = false, length = 128)
    private String deviceId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "linked_at", nullable = false)
    private Instant linkedAt = Instant.now();

    protected DeviceLink() {}

    public DeviceLink(String deviceId, UUID userId) {
        this.id = UUID.randomUUID();
        this.deviceId = deviceId;
        this.userId = userId;
        this.linkedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getDeviceId() { return deviceId; }
    public UUID getUserId() { return userId; }
    public Instant getLinkedAt() { return linkedAt; }
}
