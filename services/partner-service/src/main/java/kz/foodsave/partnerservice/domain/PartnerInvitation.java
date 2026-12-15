package kz.foodsave.partnerservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

@Entity
@Table(name = "partner_invitations", schema = "partners")
public class PartnerInvitation {

    public enum Status { PENDING, ACCEPTED, EXPIRED, REVOKED }

    private static final Duration TTL = Duration.ofHours(72);
    private static final SecureRandom RND = new SecureRandom();

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(nullable = false, length = 255)
    private String email;

    @Column(nullable = false, length = 32)
    private String role;          // PartnerStaff.Role

    @Column(nullable = false, unique = true, length = 64)
    private String token;

    @Column(nullable = false, length = 16)
    private String status = Status.PENDING.name();

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "accepted_by")
    private UUID acceptedBy;

    protected PartnerInvitation() {}

    public PartnerInvitation(UUID partnerId, String email, PartnerStaff.Role role, UUID createdBy) {
        if (role == PartnerStaff.Role.PARTNER_OWNER) {
            throw new IllegalArgumentException("Cannot invite as OWNER — only one owner per partner");
        }
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.email = email.trim().toLowerCase();
        this.role = role.name();
        this.token = generateToken();
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
        this.expiresAt = this.createdAt.plus(TTL);
    }

    public boolean isUsable() {
        return Status.PENDING.name().equals(status) && expiresAt.isAfter(Instant.now());
    }

    public void accept(UUID acceptedBy) {
        if (!Status.PENDING.name().equals(status)) {
            throw new IllegalStateException("Invitation is not PENDING (current: " + status + ")");
        }
        if (expiresAt.isBefore(Instant.now())) {
            this.status = Status.EXPIRED.name();
            throw new IllegalStateException("Invitation expired");
        }
        this.status = Status.ACCEPTED.name();
        this.acceptedAt = Instant.now();
        this.acceptedBy = acceptedBy;
    }

    /**
     * Статус для клиента: просроченное, но не закрытое приглашение в базе
     * остаётся PENDING — показываем его как EXPIRED.
     */
    public Status effectiveStatus() {
        Status stored = getStatus();
        if (stored == Status.PENDING && !expiresAt.isAfter(Instant.now())) return Status.EXPIRED;
        return stored;
    }

    /**
     * Отправить приглашение заново: новый токен (старая ссылка из письма
     * перестаёт работать) и новый срок. Принятое или отозванное не оживляем.
     */
    public void renew() {
        Status stored = getStatus();
        if (stored != Status.PENDING && stored != Status.EXPIRED) {
            throw new IllegalStateException("Invitation cannot be renewed (current: " + status + ")");
        }
        this.status = Status.PENDING.name();
        this.token = generateToken();
        this.expiresAt = Instant.now().plus(TTL);
    }

    public void revoke() {
        if (Status.PENDING.name().equals(status)) {
            this.status = Status.REVOKED.name();
        }
    }

    private static String generateToken() {
        byte[] buf = new byte[24];
        RND.nextBytes(buf);
        return HexFormat.of().formatHex(buf);   // 48 hex chars
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public String getEmail() { return email; }
    public PartnerStaff.Role getRole() { return PartnerStaff.Role.valueOf(role); }
    public String getToken() { return token; }
    public Status getStatus() { return Status.valueOf(status); }
    public Instant getExpiresAt() { return expiresAt; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
}
