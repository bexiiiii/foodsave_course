package kz.foodsave.reviewservice.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface FoodSaveFindVideoRepository extends JpaRepository<FoodSaveFindVideo, UUID> {
    boolean existsByOrderId(UUID orderId);
    Optional<FoodSaveFindVideo> findByIdAndCustomerId(UUID id, UUID customerId);
    Page<FoodSaveFindVideo> findByStatusOrderByPublishedAtDesc(FindVideoStatus status, Pageable pageable);
    Page<FoodSaveFindVideo> findByStatusOrderByCreatedAtAsc(FindVideoStatus status, Pageable pageable);
    Page<FoodSaveFindVideo> findByCustomerIdOrderByCreatedAtDesc(UUID customerId, Pageable pageable);
    @Query(value = """
            SELECT v.* FROM reviews.foodsave_find_videos v
            LEFT JOIN reviews.foodsave_find_video_votes vote ON vote.video_id = v.id
            WHERE v.status = 'PUBLISHED' AND v.published_at >= :since
            GROUP BY v.id ORDER BY COUNT(vote.id) DESC, v.published_at DESC
            """, nativeQuery = true)
    Page<FoodSaveFindVideo> weeklyLeaders(Instant since, Pageable pageable);
}
