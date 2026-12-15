package kz.foodsave.reviewservice.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ReviewRepository extends JpaRepository<Review, UUID> {

    Optional<Review> findByOrderId(UUID orderId);

    Page<Review> findByPartnerIdAndStatus(UUID partnerId, ReviewStatus status, Pageable pageable);

    @Query("SELECT AVG(r.rating) FROM Review r WHERE r.partnerId = :partnerId AND r.status = kz.foodsave.reviewservice.domain.ReviewStatus.PUBLISHED")
    Double avgRatingByPartner(@Param("partnerId") UUID partnerId);

    @Query("SELECT COUNT(r) FROM Review r WHERE r.partnerId = :partnerId AND r.status = kz.foodsave.reviewservice.domain.ReviewStatus.PUBLISHED")
    long countByPartner(@Param("partnerId") UUID partnerId);

    /**
     * Сколько отзывов на каждую оценку — гистограмма в карточке рейтинга.
     * Одним запросом, а не пятью счётчиками: строк с оценкой без отзывов
     * просто не будет, и нули дорисовывает вызывающий.
     */
    @Query("""
            SELECT r.rating AS rating, COUNT(r) AS total
              FROM Review r
             WHERE r.partnerId = :partnerId
               AND r.status = kz.foodsave.reviewservice.domain.ReviewStatus.PUBLISHED
             GROUP BY r.rating
            """)
    java.util.List<RatingBucket> ratingDistribution(@Param("partnerId") UUID partnerId);

    interface RatingBucket {
        short getRating();
        long getTotal();
    }

    /** Вкладка «С ответом»: ответ заведения уже написан. */
    Page<Review> findByPartnerIdAndStatusAndPartnerReplyIsNotNull(
            UUID partnerId, ReviewStatus status, Pageable pageable);

    /** Вкладка «Без ответа» — то, что ждёт реакции заведения. */
    Page<Review> findByPartnerIdAndStatusAndPartnerReplyIsNull(
            UUID partnerId, ReviewStatus status, Pageable pageable);
}
