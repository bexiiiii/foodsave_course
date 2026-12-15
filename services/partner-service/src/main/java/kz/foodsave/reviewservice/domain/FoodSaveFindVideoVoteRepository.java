package kz.foodsave.reviewservice.domain;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FoodSaveFindVideoVoteRepository extends JpaRepository<FoodSaveFindVideoVote, UUID> {
    boolean existsByVideoIdAndCustomerId(UUID videoId, UUID customerId);
    long countByVideoId(UUID videoId);
}
