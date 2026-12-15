package kz.foodsave.reviewservice.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

import java.util.UUID;

/** Отзывы одного покупателя — для его карточки в админке. */
public interface CustomerReviewRepository extends Repository<Review, UUID> {

    Page<Review> findByCustomerIdOrderByCreatedAtDesc(UUID customerId, Pageable pageable);
}
