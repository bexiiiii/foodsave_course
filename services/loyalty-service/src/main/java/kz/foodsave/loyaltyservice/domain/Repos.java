package kz.foodsave.loyaltyservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public final class Repos {
    private Repos() {}

    public interface UserScoreRepo extends JpaRepository<UserScore, UUID> {
        Optional<UserScore> findByReferralCode(String referralCode);

        /**
         * Заводит строку очков, если её ещё нет. Через save() это делать нельзя:
         * два параллельных первых запроса одного пользователя дают гонку на
         * первичном ключе, а откатившаяся транзакция уносит с собой и чтение.
         */
        @org.springframework.data.jpa.repository.Modifying
        @org.springframework.data.jpa.repository.Query(value = """
                INSERT INTO loyalty.user_scores
                    (user_id, points, food_saved_grams, orders_completed, level,
                     referral_code, created_at, updated_at)
                VALUES (:userId, 0, 0, 0, 'NEWCOMER', :code, now(), now())
                ON CONFLICT (user_id) DO NOTHING
                """, nativeQuery = true)
        int insertIfAbsent(@org.springframework.data.repository.query.Param("userId") UUID userId,
                           @org.springframework.data.repository.query.Param("code") String code);

        /** Кого пригласил этот пользователь — экран «Мои приглашения». */
        java.util.List<UserScore> findByReferredByOrderByCreatedAtDesc(UUID referredBy);
        long countByFoodSavedGramsGreaterThan(long grams);
        java.util.List<UserScore> findTop20ByOrderByFoodSavedGramsDesc();
    }

    public interface ScoreEventRepo extends JpaRepository<ScoreEvent, UUID> {
        java.util.List<ScoreEvent> findByUserIdOrderByCreatedAtDesc(UUID userId);
        long countByUserIdAndReason(UUID userId, String reason);
        boolean existsByOrderIdAndReason(UUID orderId, String reason);

        /** Журнал ручных корректировок: reason = "ADJUSTMENT" или "ADJUSTMENT:причина". */
        org.springframework.data.domain.Page<ScoreEvent> findByReasonStartingWithOrderByCreatedAtDesc(
                String reasonPrefix, org.springframework.data.domain.Pageable pageable);

        org.springframework.data.domain.Page<ScoreEvent> findByUserIdAndReasonStartingWithOrderByCreatedAtDesc(
                UUID userId, String reasonPrefix, org.springframework.data.domain.Pageable pageable);
    }

    public interface PromocodeRepo extends JpaRepository<Promocode, UUID> {
        Optional<Promocode> findByCode(String code);
    }

    public interface BonusRulesRepo extends JpaRepository<BonusRules, Short> {}

    public interface ReferralCampaignRepo extends JpaRepository<ReferralCampaign, UUID> {
        /** Кандидаты на «живую» кампанию; окно дат проверяет ReferralCampaign.isLiveNow. */
        java.util.List<ReferralCampaign> findByActiveTrue();
    }

    public interface UserAchievementRepo extends JpaRepository<UserAchievement, UserAchievement.Key> {
        java.util.List<UserAchievement> findByUserId(UUID userId);
    }
}
