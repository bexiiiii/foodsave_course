package kz.foodsave.reviewservice.application;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.net.URI;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import kz.foodsave.proto.order.GetOrderRequest;
import kz.foodsave.proto.order.OrderResponse;
import kz.foodsave.proto.order.OrderServiceGrpc;
import kz.foodsave.proto.order.OrderStatus;
import kz.foodsave.reviewservice.domain.FindVideoStatus;
import kz.foodsave.reviewservice.domain.FoodSaveFindVideo;
import kz.foodsave.reviewservice.domain.FoodSaveFindVideoRepository;
import kz.foodsave.reviewservice.domain.FoodSaveFindVideoVote;
import kz.foodsave.reviewservice.domain.FoodSaveFindVideoVoteRepository;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class FoodSaveFindVideoService {
    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(FoodSaveFindVideoService.class);
    private final FoodSaveFindVideoRepository videos;
    private final FoodSaveFindVideoVoteRepository votes;
    private final OrderServiceGrpc.OrderServiceBlockingStub orders;
    private final EventPublisher events;

    public FoodSaveFindVideoService(FoodSaveFindVideoRepository videos,
                                    FoodSaveFindVideoVoteRepository votes,
                                    OrderServiceGrpc.OrderServiceBlockingStub orders,
                                    EventPublisher events) {
        this.videos = videos; this.votes = votes; this.orders = orders; this.events = events;
    }

    public FoodSaveFindVideo submit(UUID customerId, UUID orderId, UUID videoFileId,
                                    String externalUrl, String caption) {
        if (videos.existsByOrderId(orderId)) throw new ConflictException("A FoodSave find is already submitted for this order");
        if ((videoFileId == null) == (externalUrl == null || externalUrl.isBlank())) {
            throw new FoodSaveException("BAD_REQUEST", "Provide exactly one find source");
        }
        String safeExternalUrl = externalUrl == null || externalUrl.isBlank()
                ? null : validatedExternalUrl(externalUrl);
        OrderResponse order = getCompletedOrder(customerId, orderId);
        return videos.save(new FoodSaveFindVideo(orderId, customerId,
                UUID.fromString(order.getPartnerId()), videoFileId, safeExternalUrl, caption));
    }

    @Transactional(readOnly = true)
    public Page<FoodSaveFindVideo> feed(Pageable pageable) {
        return videos.findByStatusOrderByPublishedAtDesc(FindVideoStatus.PUBLISHED, pageable);
    }

    @Transactional(readOnly = true)
    public Page<FoodSaveFindVideo> weeklyLeaders(Pageable pageable) {
        return videos.weeklyLeaders(Instant.now().minus(7, ChronoUnit.DAYS), pageable);
    }

    @Transactional(readOnly = true)
    public Page<FoodSaveFindVideo> mine(UUID customerId, Pageable pageable) {
        return videos.findByCustomerIdOrderByCreatedAtDesc(customerId, pageable);
    }

    public long vote(UUID customerId, UUID videoId) {
        FoodSaveFindVideo video = videos.findById(videoId).orElseThrow(() -> new NotFoundException("FoodSaveFindVideo", videoId.toString()));
        if (video.getStatus() != FindVideoStatus.PUBLISHED) throw new FoodSaveException("NOT_AVAILABLE", "Video is not published");
        if (video.getCustomerId().equals(customerId)) throw new FoodSaveException("BAD_REQUEST", "You cannot vote for your own video");
        if (votes.existsByVideoIdAndCustomerId(videoId, customerId)) return votes.countByVideoId(videoId);
        votes.save(new FoodSaveFindVideoVote(videoId, customerId));
        return votes.countByVideoId(videoId);
    }

    public FoodSaveFindVideo moderate(UUID videoId, FindVideoStatus status, String note, UUID moderator) {
        if (status == FindVideoStatus.PENDING) throw new FoodSaveException("BAD_REQUEST", "Moderation must publish, reject, or delete");
        FoodSaveFindVideo video = videos.findById(videoId).orElseThrow(() -> new NotFoundException("FoodSaveFindVideo", videoId.toString()));
        boolean newlyPublished = video.getStatus() != FindVideoStatus.PUBLISHED && status == FindVideoStatus.PUBLISHED;
        video.moderate(status, note, moderator);
        if (newlyPublished) {
            try {
                events.publish(RabbitExchanges.ORDER_EVENTS, RabbitExchanges.Routing.FOODSAVE_FIND_PUBLISHED,
                        java.util.Map.of("customerId", video.getCustomerId().toString(),
                                "findId", video.getId().toString()),
                        "FOODSAVE_FIND_PUBLISHED");
            } catch (Exception e) {
                log.warn("Failed to publish foodsave.find.published event: {}", e.getMessage());
            }
        }
        return video;
    }

    @Transactional(readOnly = true)
    public Page<FoodSaveFindVideo> pending(Pageable pageable) {
        return videos.findByStatusOrderByCreatedAtAsc(FindVideoStatus.PENDING, pageable);
    }

    public long votesFor(UUID videoId) { return votes.countByVideoId(videoId); }

    private OrderResponse getCompletedOrder(UUID customerId, UUID orderId) {
        try {
            OrderResponse order = orders.withDeadlineAfter(5, TimeUnit.SECONDS)
                    .getOrder(GetOrderRequest.newBuilder().setId(orderId.toString()).build());
            if (!customerId.toString().equals(order.getCustomerId())) throw new FoodSaveException("FORBIDDEN", "Not your order");
            if (order.getStatus() != OrderStatus.COMPLETED) throw new ConflictException("Order is not completed");
            return order;
        } catch (FoodSaveException e) { throw e; }
        catch (Exception e) { throw new NotFoundException("Order", orderId.toString()); }
    }

    private static String validatedExternalUrl(String value) {
        try {
            URI uri = URI.create(value.trim());
            if (!uri.isAbsolute() || uri.getHost() == null ||
                    !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
                throw new IllegalArgumentException("Invalid URL");
            }
            return uri.toString();
        } catch (IllegalArgumentException e) {
            throw new FoodSaveException("BAD_REQUEST", "External URL must be a valid http(s) URL");
        }
    }
}
