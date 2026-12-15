package kz.foodsave.loyaltyservice.grpc;

import io.grpc.stub.StreamObserver;
import kz.foodsave.loyaltyservice.application.LoyaltyService;
import kz.foodsave.loyaltyservice.domain.UserScore;
import kz.foodsave.proto.loyalty.ApplyPromoRequest;
import kz.foodsave.proto.loyalty.ApplyPromoResponse;
import kz.foodsave.proto.loyalty.GetScoreRequest;
import kz.foodsave.proto.loyalty.LoyaltyServiceGrpc;
import kz.foodsave.proto.loyalty.ScoreResponse;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class LoyaltyGrpcService extends LoyaltyServiceGrpc.LoyaltyServiceImplBase {

    private final LoyaltyService loyalty;

    public LoyaltyGrpcService(LoyaltyService loyalty) {
        this.loyalty = loyalty;
    }

    @Override
    public void getScore(GetScoreRequest req, StreamObserver<ScoreResponse> obs) {
        UserScore s = loyalty.scoreOf(UUID.fromString(req.getUserId()));
        obs.onNext(ScoreResponse.newBuilder()
                .setPoints(s.getPoints())
                .setLevel(s.getLevel())
                .build());
        obs.onCompleted();
    }

    @Override
    public void applyPromo(ApplyPromoRequest req, StreamObserver<ApplyPromoResponse> obs) {
        var r = loyalty.validatePromo(req.getCode(), req.getOrderAmountCents());
        obs.onNext(ApplyPromoResponse.newBuilder()
                .setValid(r.valid())
                .setDiscountCents(r.discountCents())
                .setError(r.error() == null ? "" : r.error())
                .build());
        obs.onCompleted();
    }
}
