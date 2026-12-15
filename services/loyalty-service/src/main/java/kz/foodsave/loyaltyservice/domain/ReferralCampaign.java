package kz.foodsave.loyaltyservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "referral_campaigns", schema = "loyalty")
public class ReferralCampaign {

    @Id
    private UUID id;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "inviter_bonus", nullable = false)
    private int inviterBonus;

    @Column(name = "invitee_bonus", nullable = false)
    private int inviteeBonus;

    @Column(nullable = false, length = 64)
    private String audience = "ALL";

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at")
    private Instant endsAt;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected ReferralCampaign() {}

    public ReferralCampaign(String name, int inviterBonus, int inviteeBonus, String audience,
                            Instant startsAt, Instant endsAt, boolean active, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.inviterBonus = inviterBonus;
        this.inviteeBonus = inviteeBonus;
        this.audience = audience == null ? "ALL" : audience;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.active = active;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void setActive(boolean active) { this.active = active; }

    public boolean isLiveNow(Instant now) {
        return active && !now.isBefore(startsAt) && (endsAt == null || !now.isAfter(endsAt));
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public int getInviterBonus() { return inviterBonus; }
    public int getInviteeBonus() { return inviteeBonus; }
    public String getAudience() { return audience; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
}
