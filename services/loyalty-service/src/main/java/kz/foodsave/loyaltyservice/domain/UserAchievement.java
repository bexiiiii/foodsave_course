package kz.foodsave.loyaltyservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "user_achievements", schema = "loyalty")
@IdClass(UserAchievement.Key.class)
public class UserAchievement {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Id
    @Column(name = "achievement_id", length = 64)
    private String achievementId;

    @Column(name = "awarded_at", nullable = false)
    private Instant awardedAt = Instant.now();

    protected UserAchievement() {}

    public UserAchievement(UUID userId, String achievementId) {
        this.userId = userId;
        this.achievementId = achievementId;
        this.awardedAt = Instant.now();
    }

    public UUID getUserId() { return userId; }
    public String getAchievementId() { return achievementId; }
    public Instant getAwardedAt() { return awardedAt; }

    public static class Key implements Serializable {
        private UUID userId;
        private String achievementId;

        public Key() {}
        public Key(UUID userId, String achievementId) {
            this.userId = userId;
            this.achievementId = achievementId;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Key key)) return false;
            return Objects.equals(userId, key.userId) && Objects.equals(achievementId, key.achievementId);
        }

        @Override
        public int hashCode() { return Objects.hash(userId, achievementId); }
    }
}
