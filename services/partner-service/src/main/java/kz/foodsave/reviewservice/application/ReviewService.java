package kz.foodsave.reviewservice.application;

import kz.foodsave.proto.order.GetOrderRequest;
import kz.foodsave.proto.order.OrderResponse;
import kz.foodsave.proto.order.OrderServiceGrpc;
import kz.foodsave.proto.order.OrderStatus;
import kz.foodsave.reviewservice.domain.PartnerRatingCache;
import kz.foodsave.reviewservice.domain.PartnerRatingCacheRepository;
import kz.foodsave.reviewservice.domain.Review;
import kz.foodsave.reviewservice.domain.ReviewRepository;
import kz.foodsave.reviewservice.domain.ReviewStatus;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
@Transactional
public class ReviewService {

    private final ReviewRepository repo;
    private final PartnerRatingCacheRepository cache;
    private final kz.foodsave.reviewservice.domain.ReviewReportRepository reports;
    private final OrderServiceGrpc.OrderServiceBlockingStub orderStub;
    private final kz.foodsave.proto.box.BoxServiceGrpc.BoxServiceBlockingStub boxStub;
    private final kz.foodsave.proto.user.UserServiceGrpc.UserServiceBlockingStub userStub;
    private final EventPublisher events;
    private final Set<String> bannedWords;

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(ReviewService.class);

    public ReviewService(ReviewRepository repo,
                         PartnerRatingCacheRepository cache,
                         kz.foodsave.reviewservice.domain.ReviewReportRepository reports,
                         OrderServiceGrpc.OrderServiceBlockingStub orderStub,
                         kz.foodsave.proto.box.BoxServiceGrpc.BoxServiceBlockingStub boxStub,
                         kz.foodsave.proto.user.UserServiceGrpc.UserServiceBlockingStub userStub,
                         EventPublisher events,
                         @Value("#{'${foodsave.review.banned-words:блять,хуй,пизд,fuck,shit}'.split(',')}")
                         Set<String> bannedWords) {
        this.repo = repo;
        this.cache = cache;
        this.reports = reports;
        this.orderStub = orderStub;
        this.boxStub = boxStub;
        this.userStub = userStub;
        this.events = events;
        this.bannedWords = bannedWords;
    }

    public Review create(UUID customerId, UUID orderId, int rating, String text) {
        return create(customerId, orderId, rating, text, null);
    }

    public Review create(UUID customerId, UUID orderId, int rating, String text,
                         java.util.List<String> photoKeys) {
        // 1. Уникальность по order_id (на уровне DB через UNIQUE, тут — friendly check)
        if (repo.findByOrderId(orderId).isPresent()) {
            throw new ConflictException("Review for this order already exists");
        }
        // 2. Заказ должен быть COMPLETED и принадлежать этому покупателю
        OrderResponse o;
        try {
            o = orderStub.withDeadlineAfter(5, TimeUnit.SECONDS)
                    .getOrder(GetOrderRequest.newBuilder().setId(orderId.toString()).build());
        } catch (Exception e) {
            throw new NotFoundException("Order", orderId.toString());
        }
        if (!o.getCustomerId().equals(customerId.toString())) {
            throw new FoodSaveException("FORBIDDEN", "Not your order");
        }
        if (o.getStatus() != OrderStatus.COMPLETED) {
            throw new ConflictException("Order is not completed");
        }
        UUID partnerId = UUID.fromString(o.getPartnerId());

        // 3. Авто-модерация
        ReviewStatus status = containsBanned(text) ? ReviewStatus.PENDING : ReviewStatus.PUBLISHED;
        Review r = new Review(orderId, customerId, partnerId, rating, text);
        if (photoKeys != null && !photoKeys.isEmpty()) {
            if (photoKeys.size() > 3) {
                throw new FoodSaveException("BAD_REQUEST", "Max 3 review photos");
            }
            r.setPhotoKeys(String.join(",", photoKeys));
        }
        if (status != ReviewStatus.PUBLISHED) {
            r.moderate(status, "auto: banned words detected", null);
        }
        r.setSnapshots(boxTitleOf(o.getBoxId()), displayNameOf(customerId));
        repo.save(r);
        if (status == ReviewStatus.PUBLISHED) {
            recomputeRating(partnerId);
        }
        if (events != null) {
            try {
                // Поля сверх orderId/customerId — для «Новый отзыв» заведению и
                // «Низкая оценка» во входящие админки (notification-service).
                java.util.Map<String, Object> payload = new java.util.HashMap<>();
                payload.put("orderId", orderId.toString());
                payload.put("customerId", customerId.toString());
                payload.put("partnerId", partnerId.toString());
                payload.put("reviewId", r.getId() == null ? null : r.getId().toString());
                payload.put("rating", rating);
                payload.put("text", text);
                payload.put("boxTitle", r.getBoxTitle());
                payload.put("status", status.name());
                events.publish(RabbitExchanges.ORDER_EVENTS, RabbitExchanges.Routing.ORDER_REVIEWED,
                        payload, "ORDER_REVIEWED");
            } catch (Exception e) {
                log.warn("Failed to publish order.reviewed event: {}", e.getMessage());
            }
        }
        return r;
    }

    @Transactional(readOnly = true)
    public boolean hasReviewForOrder(UUID orderId) {
        return repo.findByOrderId(orderId).isPresent();
    }

    @Transactional(readOnly = true)
    public java.util.Optional<Review> byOrder(UUID orderId, UUID customerId) {
        return repo.findByOrderId(orderId).filter(r -> r.getCustomerId().equals(customerId));
    }

    @Transactional(readOnly = true)
    public boolean canReview(UUID orderId, UUID customerId) {
        if (repo.findByOrderId(orderId).isPresent()) return false;
        try {
            OrderResponse o = orderStub.withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getOrder(GetOrderRequest.newBuilder().setId(orderId.toString()).build());
            return o.getCustomerId().equals(customerId.toString()) && o.getStatus() == OrderStatus.COMPLETED;
        } catch (Exception e) {
            return false;
        }
    }

    @Transactional(readOnly = true)
    public Page<Review> publishedByPartner(UUID partnerId, Pageable pageable) {
        return repo.findByPartnerIdAndStatus(partnerId, ReviewStatus.PUBLISHED, pageable);
    }

    /**
     * Список для кабинета заведения. Вкладки экрана — три состояния карточки:
     * {@code answered = null} все, {@code false} ждут ответа, {@code true} отвеченные.
     */
    @Transactional(readOnly = true)
    public Page<Review> partnerReviews(UUID partnerId, Boolean answered, Pageable pageable) {
        if (answered == null) {
            return repo.findByPartnerIdAndStatus(partnerId, ReviewStatus.PUBLISHED, pageable);
        }
        return answered
                ? repo.findByPartnerIdAndStatusAndPartnerReplyIsNotNull(partnerId, ReviewStatus.PUBLISHED, pageable)
                : repo.findByPartnerIdAndStatusAndPartnerReplyIsNull(partnerId, ReviewStatus.PUBLISHED, pageable);
    }

    /** Гистограмма «сколько каких оценок». Оценки без отзывов возвращаются нулями. */
    @Transactional(readOnly = true)
    public java.util.Map<Integer, Long> ratingDistribution(UUID partnerId) {
        java.util.Map<Integer, Long> result = new java.util.LinkedHashMap<>();
        for (int star = 5; star >= 1; star--) result.put(star, 0L);
        for (var bucket : repo.ratingDistribution(partnerId)) {
            result.put((int) bucket.getRating(), bucket.getTotal());
        }
        return result;
    }

    /**
     * Имена покупателей для страницы отзывов. У отзывов, оставленных до
     * появления снимков, имени в базе нет — добираем одним батчем, а не
     * вызовом на строку.
     */
    @Transactional(readOnly = true)
    public java.util.Map<UUID, String> namesFor(java.util.Collection<Review> reviews) {
        java.util.List<String> missing = reviews.stream()
                .filter(r -> r.getCustomerName() == null || r.getCustomerName().isBlank())
                .map(r -> r.getCustomerId().toString())
                .distinct()
                .toList();
        if (missing.isEmpty()) return java.util.Map.of();
        try {
            var response = userStub.withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getUsersByIds(kz.foodsave.proto.user.GetUsersByIdsRequest.newBuilder()
                            .addAllUserIds(missing).build());
            java.util.Map<UUID, String> names = new java.util.HashMap<>();
            for (var user : response.getUsersList()) {
                String name = shortName(user.getFirstName(), user.getLastName());
                if (name == null) continue;
                // В customer_id у отзыва может лежать любой из двух идентификаторов
                // человека, поэтому кладём оба ключа — иначе имя не находится
                // ровно в том случае, ради которого запрос и делался.
                names.put(UUID.fromString(user.getId()), name);
                if (!user.getKeycloakId().isBlank()) {
                    names.put(UUID.fromString(user.getKeycloakId()), name);
                }
            }
            return names;
        } catch (Exception e) {
            log.warn("cannot resolve reviewer names: {}", e.getMessage());
            return java.util.Map.of();
        }
    }

    private String boxTitleOf(String boxId) {
        if (boxId == null || boxId.isBlank()) return null;
        try {
            // GetBox отдаёт только то, что можно купить сейчас, а отзыв пишут
            // после выдачи — к этому моменту бокс обычно уже распродан.
            var response = boxStub.withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getBoxTitles(kz.foodsave.proto.box.BoxTitlesRequest.newBuilder()
                            .addBoxIds(boxId).build());
            return response.getTitlesCount() == 0 ? null : emptyToNull(response.getTitles(0).getTitle());
        } catch (Exception e) {
            log.warn("cannot snapshot box title for {}: {}", boxId, e.getMessage());
            return null;
        }
    }

    private String displayNameOf(UUID customerId) {
        try {
            var user = userStub.withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getUser(kz.foodsave.proto.user.GetUserRequest.newBuilder()
                            .setUserId(customerId.toString()).build());
            return shortName(user.getFirstName(), user.getLastName());
        } catch (Exception e) {
            log.warn("cannot snapshot reviewer name for {}: {}", customerId, e.getMessage());
            return null;
        }
    }

    /**
     * «Михаил С.»: заведение видит, кто оставил отзыв, но не получает
     * фамилию целиком — для ответа на отзыв она не нужна.
     */
    private static String shortName(String firstName, String lastName) {
        String first = emptyToNull(firstName);
        String last = emptyToNull(lastName);
        if (first == null) return null;
        return last == null ? first : first + " " + last.charAt(0) + ".";
    }

    private static String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * Рейтинги нескольких заведений одним запросом — для списка в админке.
     * Пустой список id — все заведения, у которых есть кэш рейтинга.
     */
    @Transactional(readOnly = true)
    public java.util.List<PartnerRatingCache> ratings(java.util.Collection<UUID> partnerIds) {
        return partnerIds == null || partnerIds.isEmpty()
                ? cache.findAll()
                : cache.findAllById(partnerIds);
    }

    /**
     * Кэш заполняется только при создании и модерации отзыва, поэтому отзывы,
     * появившиеся мимо сервиса (импорт, сид, потерянный кэш), давали рейтинг 0
     * при живых отзывах. Если строки кэша нет — считаем и сохраняем.
     */
    @Transactional
    public PartnerRatingCache rating(UUID partnerId) {
        return cache.findById(partnerId).orElseGet(() -> {
            recomputeRating(partnerId);
            return cache.findById(partnerId).orElseGet(() -> new PartnerRatingCache(partnerId));
        });
    }

    public Review moderate(UUID reviewId, ReviewStatus newStatus, String note, UUID moderator) {
        Review r = repo.findById(reviewId).orElseThrow(() -> new NotFoundException("Review", reviewId.toString()));
        ReviewStatus prev = r.getStatus();
        r.moderate(newStatus, note, moderator);
        if (prev == ReviewStatus.PUBLISHED || newStatus == ReviewStatus.PUBLISHED) {
            recomputeRating(r.getPartnerId());
        }
        return r;
    }

    public void delete(UUID reviewId, UUID moderator) {
        Review r = repo.findById(reviewId).orElseThrow(() -> new NotFoundException("Review", reviewId.toString()));
        boolean wasPublished = r.getStatus() == ReviewStatus.PUBLISHED;
        r.softDelete(moderator);
        if (wasPublished) recomputeRating(r.getPartnerId());
    }

    /** Ответ партнёра на отзыв о его заведении. */
    public Review reply(UUID partnerId, UUID reviewId, String text) {
        Review r = repo.findById(reviewId).orElseThrow(() -> new NotFoundException("Review", reviewId.toString()));
        if (!r.getPartnerId().equals(partnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Review belongs to another partner");
        }
        r.reply(text);
        return r;
    }

    /** Жалоба на отзыв — уходит в очередь модерации. */
    public kz.foodsave.reviewservice.domain.ReviewReport report(UUID reviewId, UUID reporterId,
                                                                String reporterRole, String reason, String comment) {
        Review review = repo.findById(reviewId)
                .orElseThrow(() -> new NotFoundException("Review", reviewId.toString()));
        var saved = reports.save(new kz.foodsave.reviewservice.domain.ReviewReport(
                reviewId, reporterId, reporterRole, reason, comment));
        if (events != null) {
            try {
                java.util.Map<String, Object> payload = new java.util.HashMap<>();
                payload.put("reviewId", reviewId.toString());
                payload.put("reportId", saved.getId() == null ? null : saved.getId().toString());
                payload.put("partnerId", review.getPartnerId() == null ? null : review.getPartnerId().toString());
                payload.put("reporterRole", reporterRole);
                payload.put("reason", reason);
                payload.put("rating", review.getRating());
                events.publish(RabbitExchanges.ORDER_EVENTS, RabbitExchanges.Routing.REVIEW_REPORTED,
                        payload, "REVIEW_REPORTED");
            } catch (Exception e) {
                log.warn("Failed to publish review.reported event: {}", e.getMessage());
            }
        }
        return saved;
    }

    @Transactional(readOnly = true)
    public Page<kz.foodsave.reviewservice.domain.ReviewReport> listReports(String status, Pageable pageable) {
        String st = (status == null || status.isBlank()) ? "OPEN" : status;
        return reports.findByStatusOrderByCreatedAtDesc(st, pageable);
    }

    public kz.foodsave.reviewservice.domain.ReviewReport resolveReport(UUID reportId, String status, UUID by) {
        var rep = reports.findById(reportId)
                .orElseThrow(() -> new NotFoundException("ReviewReport", reportId.toString()));
        rep.resolve(status, by);
        return rep;
    }

    private void recomputeRating(UUID partnerId) {
        Double avg = repo.avgRatingByPartner(partnerId);
        long count = repo.countByPartner(partnerId);
        BigDecimal rounded = avg == null ? BigDecimal.ZERO
                : BigDecimal.valueOf(avg).setScale(2, RoundingMode.HALF_UP);
        PartnerRatingCache c = cache.findById(partnerId).orElseGet(() -> new PartnerRatingCache(partnerId));
        c.update(rounded, (int) count);
        cache.save(c);
    }

    private boolean containsBanned(String text) {
        if (text == null || text.isBlank()) return false;
        String lower = text.toLowerCase();
        for (String w : bannedWords) {
            if (!w.isBlank() && lower.contains(w.toLowerCase())) return true;
        }
        return false;
    }
}
