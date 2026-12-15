package kz.foodsave.reviewservice.grpc;

import io.grpc.stub.StreamObserver;
import kz.foodsave.proto.review.PartnerRatingRequest;
import kz.foodsave.proto.review.PartnerRatingResponse;
import kz.foodsave.proto.review.ReviewServiceGrpc;
import kz.foodsave.reviewservice.application.ReviewService;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class ReviewGrpcService extends ReviewServiceGrpc.ReviewServiceImplBase {

    private final ReviewService reviews;

    public ReviewGrpcService(ReviewService reviews) {
        this.reviews = reviews;
    }

    @Override
    public void getPartnerRating(PartnerRatingRequest req, StreamObserver<PartnerRatingResponse> obs) {
        var c = reviews.rating(UUID.fromString(req.getPartnerId()));
        obs.onNext(PartnerRatingResponse.newBuilder()
                .setAvgRating(c.getAvgRating().doubleValue())
                .setCount(c.getReviewCount())
                .build());
        obs.onCompleted();
    }

    @Override
    public void hasReview(kz.foodsave.proto.review.HasReviewRequest req,
                          StreamObserver<kz.foodsave.proto.review.HasReviewResponse> obs) {
        try {
            boolean exists = reviews.hasReviewForOrder(UUID.fromString(req.getOrderId()));
            obs.onNext(kz.foodsave.proto.review.HasReviewResponse.newBuilder().setHasReview(exists).build());
            obs.onCompleted();
        } catch (IllegalArgumentException e) {
            obs.onError(io.grpc.Status.INVALID_ARGUMENT.withDescription("Invalid orderId").asRuntimeException());
        } catch (Exception e) {
            obs.onError(io.grpc.Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }
}
