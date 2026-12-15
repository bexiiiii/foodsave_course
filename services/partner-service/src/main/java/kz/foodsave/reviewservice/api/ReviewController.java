package kz.foodsave.reviewservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kz.foodsave.reviewservice.application.ReviewService;
import kz.foodsave.reviewservice.domain.PartnerRatingCache;
import kz.foodsave.reviewservice.domain.Review;
import kz.foodsave.reviewservice.domain.ReviewStatus;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@RestController
@Tag(name = "Reviews")
public class ReviewController {

    private final ReviewService reviews;

    public ReviewController(ReviewService reviews) {
        this.reviews = reviews;
    }

    public record CreateReviewRequest(
            @NotNull UUID orderId,
            @Min(1) @Max(5) int rating,
            @Size(max = 2000) String text,
            @Size(max = 3) java.util.List<String> photoKeys
    ) {}

    public record ModerationRequest(
            @NotNull ReviewStatus newStatus,
            @Size(max = 500) String note
    ) {}

    public record ReplyRequest(@Size(max = 2000) String text) {}

    public record ReportRequest(
            @jakarta.validation.constraints.NotBlank String reason,
            @Size(max = 500) String comment) {}

    public record ReviewResponse(
            UUID id, UUID orderId, UUID partnerId, UUID customerId,
            int rating, String text, ReviewStatus status,
            String partnerReply, java.util.List<String> photoKeys,
            Instant createdAt
    ) {
        static ReviewResponse from(Review r) {
            java.util.List<String> keys = (r.getPhotoKeys() == null || r.getPhotoKeys().isBlank())
                    ? java.util.List.of() : java.util.List.of(r.getPhotoKeys().split(","));
            return new ReviewResponse(r.getId(), r.getOrderId(), r.getPartnerId(),
                    r.getCustomerId(), r.getRating(), r.getText(), r.getStatus(),
                    r.getPartnerReply(), keys, r.getCreatedAt());
        }
    }

    /**
     * {@code distribution} — сколько отзывов на каждую оценку, ключи «5»…«1».
     * Без неё гистограмму в карточке рейтинга нечем заполнить: средний балл
     * и общее число ничего не говорят о разбросе.
     */
    public record RatingResponse(UUID partnerId, BigDecimal avgRating, int reviewCount,
                                 java.util.Map<Integer, Long> distribution) {
        static RatingResponse from(PartnerRatingCache c, java.util.Map<Integer, Long> distribution) {
            return new RatingResponse(c.getPartnerId(), c.getAvgRating(), c.getReviewCount(), distribution);
        }
    }

    /**
     * Карточка отзыва в кабинете заведения: к самому отзыву добавлены подписи —
     * кто оставил и что покупал. Имя приходит сокращённым («Михаил С.»),
     * фамилия целиком заведению не нужна.
     */
    public record PartnerReviewResponse(
            UUID id, UUID orderId, int rating, String text,
            String customerName, String boxTitle,
            java.util.List<String> photoKeys,
            String partnerReply, Instant partnerReplyAt,
            Instant createdAt
    ) {}

    @Operation(summary = "Оставить отзыв (только после COMPLETED заказа)")
    @PostMapping("/api/v1/reviews")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<ReviewResponse> create(@Valid @RequestBody CreateReviewRequest req) {
        UUID userId = currentUserId();
        Review r = reviews.create(userId, req.orderId(), req.rating(), req.text(), req.photoKeys());
        return ResponseEntity.ok(ReviewResponse.from(r));
    }

    @Operation(summary = "Получить отзыв к заказу (если уже оставлен)")
    @GetMapping("/api/v1/reviews/order/{orderId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ReviewResponse> byOrder(@PathVariable UUID orderId) {
        return reviews.byOrder(orderId, currentUserId())
                .map(r -> ResponseEntity.ok(ReviewResponse.from(r)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @Operation(summary = "Проверить, можно ли оставить отзыв к заказу")
    @GetMapping("/api/v1/reviews/can-review/{orderId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<java.util.Map<String, Boolean>> canReview(@PathVariable UUID orderId) {
        boolean can = reviews.canReview(orderId, currentUserId());
        return ResponseEntity.ok(java.util.Map.of("canReview", can));
    }

    @Operation(summary = "Партнёр: ответить на отзыв о своём заведении")
    @PostMapping("/api/v1/partners/me/reviews/{id}/reply")
    @PreAuthorize("hasAnyRole('PARTNER','PARTNER_OWNER','PARTNER_MANAGER')")
    public ResponseEntity<ReviewResponse> reply(@PathVariable UUID id,
                                                @Valid @RequestBody ReplyRequest req) {
        return ResponseEntity.ok(ReviewResponse.from(reviews.reply(currentPartnerId(), id, req.text())));
    }

    @Operation(summary = "Пожаловаться на отзыв")
    @PostMapping("/api/v1/reviews/{id}/report")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> report(@PathVariable UUID id, @Valid @RequestBody ReportRequest req) {
        String role = SecurityUtils.currentPartnerId().isPresent() ? "PARTNER" : "CUSTOMER";
        reviews.report(id, currentUserId(), role, req.reason(), req.comment());
        return ResponseEntity.accepted().build();
    }

    @Operation(summary = "Admin: очередь жалоб на отзывы")
    @GetMapping("/api/v1/admin/reviews/reports")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public Page<kz.foodsave.reviewservice.domain.ReviewReport> reports(
            @org.springframework.web.bind.annotation.RequestParam(required = false) String status,
            Pageable pageable) {
        return reviews.listReports(status, pageable);
    }

    @Operation(summary = "Admin: решение по жалобе (DISMISSED/ACTIONED)")
    @PutMapping("/api/v1/admin/reviews/reports/{reportId}/resolve")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public kz.foodsave.reviewservice.domain.ReviewReport resolveReport(
            @PathVariable UUID reportId,
            @org.springframework.web.bind.annotation.RequestParam String status) {
        return reviews.resolveReport(reportId, status, currentUserId());
    }

    @Operation(
            summary = "Отзывы о моём заведении (кабинет партнёра)",
            description = """
                    Опубликованные отзывы о заведении текущего партнёра, свежие сверху.
                    Отличается от публичного /partners/{id}/reviews тем, что добавляет
                    подписи для карточки: имя оставившего и название купленного бокса.

                    answered — вкладки экрана: не передан — все, false — ждут ответа,
                    true — уже отвеченные.

                    Имя приходит сокращённым («Михаил С.»): для ответа на отзыв
                    фамилия целиком не нужна. Если покупатель не указал имя, поле пустое.
                    """)
    @GetMapping("/api/v1/partners/me/reviews")
    @PreAuthorize("hasAnyRole('PARTNER','PARTNER_OWNER','PARTNER_MANAGER','PARTNER_STAFF')")
    public ResponseEntity<Page<PartnerReviewResponse>> myReviews(
            @io.swagger.v3.oas.annotations.Parameter(
                    description = "true — с ответом, false — без ответа, без параметра — все")
            @org.springframework.web.bind.annotation.RequestParam(required = false) Boolean answered,
            Pageable pageable) {
        Page<Review> page = reviews.partnerReviews(currentPartnerId(), answered, pageable);
        java.util.Map<UUID, String> fallbackNames = reviews.namesFor(page.getContent());
        return ResponseEntity.ok(page.map(r -> {
            java.util.List<String> keys = (r.getPhotoKeys() == null || r.getPhotoKeys().isBlank())
                    ? java.util.List.of() : java.util.List.of(r.getPhotoKeys().split(","));
            String name = r.getCustomerName() != null && !r.getCustomerName().isBlank()
                    ? r.getCustomerName() : fallbackNames.get(r.getCustomerId());
            return new PartnerReviewResponse(r.getId(), r.getOrderId(), r.getRating(), r.getText(),
                    name, r.getBoxTitle(), keys,
                    r.getPartnerReply(), r.getPartnerReplyAt(), r.getCreatedAt());
        }));
    }

    @Operation(summary = "Опубликованные отзывы партнёра")
    @GetMapping("/api/v1/partners/{partnerId}/reviews")
    public ResponseEntity<Page<ReviewResponse>> partnerReviews(@PathVariable UUID partnerId,
                                                               Pageable pageable) {
        return ResponseEntity.ok(reviews.publishedByPartner(partnerId, pageable).map(ReviewResponse::from));
    }

    @Operation(summary = "Агрегированный рейтинг партнёра")
    @GetMapping("/api/v1/partners/{partnerId}/rating")
    public ResponseEntity<RatingResponse> partnerRating(@PathVariable UUID partnerId) {
        return ResponseEntity.ok(RatingResponse.from(
                reviews.rating(partnerId), reviews.ratingDistribution(partnerId)));
    }

    public record RatingSummary(UUID partnerId, BigDecimal avgRating, int reviewCount) {}

    @Operation(summary = "Admin: рейтинги заведений списком (ids через запятую; без ids — все)")
    @GetMapping("/api/v1/admin/partners/ratings")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<java.util.List<RatingSummary>> partnerRatings(
            @RequestParam(required = false) java.util.List<UUID> ids) {
        if (ids != null && ids.size() > 500) {
            throw new FoodSaveException("VALIDATION_ERROR", "Не больше 500 заведений за запрос");
        }
        return ResponseEntity.ok(reviews.ratings(ids).stream()
                .map(c -> new RatingSummary(c.getPartnerId(), c.getAvgRating(), c.getReviewCount()))
                .toList());
    }

    @Operation(summary = "Admin: модерация отзыва")
    @PutMapping("/api/v1/admin/reviews/{id}/moderate")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<ReviewResponse> moderate(@PathVariable UUID id,
                                                   @Valid @RequestBody ModerationRequest req) {
        return ResponseEntity.ok(ReviewResponse.from(
                reviews.moderate(id, req.newStatus(), req.note(), currentUserId())));
    }

    @Operation(summary = "Admin: soft delete отзыва")
    @DeleteMapping("/api/v1/admin/reviews/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        reviews.delete(id, currentUserId());
        return ResponseEntity.noContent().build();
    }

    private static UUID currentUserId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("FORBIDDEN", "No partner_id in JWT"));
    }
}
