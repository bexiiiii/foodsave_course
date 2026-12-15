package kz.foodsave.advertisingservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class StoryRepos {
    private StoryRepos() {}

    public interface StoryRepo extends JpaRepository<Story, UUID> {

        @Query("""
                SELECT s FROM Story s
                WHERE s.status = kz.foodsave.advertisingservice.domain.Story$Status.ACTIVE
                  AND s.startsAt <= :now AND s.endsAt >= :now
                  AND (:locale IS NULL OR s.locale IS NULL OR s.locale = :locale)
                  AND (:cityId IS NULL OR s.cityId IS NULL OR s.cityId = :cityId)
                ORDER BY s.sortOrder ASC, s.createdAt DESC
                """)
        List<Story> activeFeed(@Param("locale") String locale,
                               @Param("cityId") UUID cityId,
                               @Param("now") Instant now);

        List<Story> findByPartnerIdOrderByCreatedAtDesc(UUID partnerId);

        List<Story> findByStatusOrderByCreatedAtDesc(Story.Status status);
        List<Story> findAllByOrderByCreatedAtDesc();
    }

    public interface StoryViewRepo extends JpaRepository<StoryView, UUID> {}
}
