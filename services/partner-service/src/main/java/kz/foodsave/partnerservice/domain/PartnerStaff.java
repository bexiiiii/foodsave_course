package kz.foodsave.partnerservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "partner_staff", schema = "partners")
public class PartnerStaff {

    public enum Role { PARTNER_OWNER, PARTNER_MANAGER, PARTNER_STAFF }

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(name = "keycloak_user_id", nullable = false)
    private UUID keycloakUserId;

    @Column(nullable = false, length = 32)
    private String role;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "invited_by")
    private UUID invitedBy;

    @Column(name = "invited_at", nullable = false, updatable = false)
    private Instant invitedAt;

    protected PartnerStaff() {}

    public PartnerStaff(UUID partnerId, UUID keycloakUserId, Role role, UUID invitedBy) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.keycloakUserId = keycloakUserId;
        this.role = role.name();
        this.invitedBy = invitedBy;
        this.invitedAt = Instant.now();
    }

    public void changeRole(Role newRole) { this.role = newRole.name(); }
    public void deactivate() { this.active = false; }

    /** Повторное приглашение отключённого сотрудника: строка (partner_id, keycloak_user_id) уникальна. */
    public void reactivate(Role newRole, UUID invitedBy) {
        this.role = newRole.name();
        this.invitedBy = invitedBy;
        this.active = true;
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public UUID getKeycloakUserId() { return keycloakUserId; }
    public Role getRole() { return Role.valueOf(role); }
    public boolean isActive() { return active; }
    public Instant getInvitedAt() { return invitedAt; }
    public UUID getInvitedBy() { return invitedBy; }
}
