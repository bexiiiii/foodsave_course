package kz.foodsave.advertisingservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class Repos {
    private Repos() {}

    public interface CampaignRepo extends JpaRepository<Campaign, UUID> {

        /**
         * Клиент может не прислать локаль или город: тогда не фильтруем по ним вовсе,
         * иначе кампании с указанным языком не показывались никому.
         */
        @Query("""
                SELECT c FROM Campaign c
                WHERE c.status = kz.foodsave.advertisingservice.domain.Campaign$Status.ACTIVE
                  AND c.type = :type
                  AND (:placement IS NULL OR c.placement = :placement)
                  AND (:locale IS NULL OR c.locale IS NULL OR c.locale = :locale)
                  AND (:cityId IS NULL OR c.cityId IS NULL OR c.cityId = :cityId)
                  AND c.startsAt <= :now
                  AND c.endsAt   >= :now
                """)
        List<Campaign> findActive(@Param("type") Campaign.Type type,
                                  @Param("placement") String placement,
                                  @Param("locale") String locale,
                                  @Param("cityId") UUID cityId,
                                  @Param("now") Instant now);

        @Query("""
                SELECT c FROM Campaign c
                WHERE c.status IN (kz.foodsave.advertisingservice.domain.Campaign$Status.SCHEDULED,
                                   kz.foodsave.advertisingservice.domain.Campaign$Status.ACTIVE)
                """)
        List<Campaign> findScheduledOrActive();
    }

    public interface ImpressionRepo extends JpaRepository<Impression, UUID> {
        long countByCampaignId(UUID campaignId);
    }
}
