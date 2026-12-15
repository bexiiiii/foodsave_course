package kz.foodsave.userservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "user_sessions", schema = "users")
public class UserSession {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "keycloak_session_id", length = 64)
    private String keycloakSessionId;

    @Column(name = "device_name", length = 255)
    private String deviceName;

    @Column(name = "device_os", length = 64)
    private String deviceOs;

    @Column(name = "app_version", length = 32)
    private String appVersion;

    @Column(name = "app_context", nullable = false, length = 16)
    private String appContext;

    @Column(name = "ip_address", length = 45)
    private String ipAddress;

    @Column(name = "user_agent", columnDefinition = "text")
    private String userAgent;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revoke_reason", length = 64)
    private String revokeReason;

    protected UserSession() {}

    public UserSession(UUID userId, String deviceName, String deviceOs, String appVersion,
                       String appContext, String ipAddress, String userAgent) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.deviceName = deviceName;
        this.deviceOs = deviceOs;
        this.appVersion = appVersion;
        this.appContext = appContext;
        this.ipAddress = ipAddress;
        this.userAgent = userAgent;
        this.createdAt = Instant.now();
        this.lastSeenAt = this.createdAt;
    }

    public void touch() { this.lastSeenAt = Instant.now(); }

    public void revoke(String reason) {
        this.revokedAt = Instant.now();
        this.revokeReason = reason;
    }

    public boolean isActive() { return revokedAt == null; }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getDeviceName() { return deviceName; }
    public String getDeviceOs() { return deviceOs; }
    public String getAppVersion() { return appVersion; }
    public String getAppContext() { return appContext; }
    public String getIpAddress() { return ipAddress; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public String getRevokeReason() { return revokeReason; }
}
