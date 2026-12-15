package kz.foodsave.reviewservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.reviewservice.domain.CustomerReviewRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Admin: все отзывы покупателя (любой статус модерации). */
@RestController
@Tag(name = "Reviews (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
public class AdminCustomerReviewsController {

    private final CustomerReviewRepository reviews;

    public AdminCustomerReviewsController(CustomerReviewRepository reviews) {
        this.reviews = reviews;
    }

    @Operation(summary = "Отзывы покупателя (customerId — Keycloak id), новые сверху")
    @GetMapping("/api/v1/admin/reviews/customers/{customerId}")
    public Page<ReviewController.ReviewResponse> byCustomer(@PathVariable UUID customerId,
                                                            @RequestParam(defaultValue = "0") int page,
                                                            @RequestParam(defaultValue = "50") int size) {
        return reviews.findByCustomerIdOrderByCreatedAtDesc(customerId,
                        PageRequest.of(Math.max(0, page), Math.max(1, Math.min(100, size))))
                .map(ReviewController.ReviewResponse::from);
    }
}
