package kz.foodsave.commissionservice.grpc;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import kz.foodsave.commissionservice.application.CommissionService;
import kz.foodsave.proto.commission.CalculateRequest;
import kz.foodsave.proto.commission.CommissionResponse;
import kz.foodsave.proto.commission.CommissionServiceGrpc;
import kz.foodsave.proto.commission.GetRateRequest;
import kz.foodsave.proto.commission.RateResponse;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class CommissionGrpcService extends CommissionServiceGrpc.CommissionServiceImplBase {

    private final CommissionService service;

    public CommissionGrpcService(CommissionService service) {
        this.service = service;
    }

    @Override
    public void calculateCommission(CalculateRequest req, StreamObserver<CommissionResponse> obs) {
        try {
            CommissionService.Calculation c = service.calculate(
                    UUID.fromString(req.getPartnerId()), req.getOrderAmountCents());
            obs.onNext(CommissionResponse.newBuilder()
                    .setPartnerAmountCents(c.partnerAmountCents())
                    .setPlatformAmountCents(c.platformAmountCents())
                    .setRateApplied(c.rateApplied().doubleValue())
                    .build());
            obs.onCompleted();
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void getEffectiveRate(GetRateRequest req, StreamObserver<RateResponse> obs) {
        try {
            CommissionService.Effective e = service.effectiveFor(UUID.fromString(req.getPartnerId()));
            obs.onNext(RateResponse.newBuilder()
                    .setRatePercent(e.rate().doubleValue())
                    .setIsOverride(e.override())
                    .build());
            obs.onCompleted();
        } catch (IllegalArgumentException ex) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }
}
