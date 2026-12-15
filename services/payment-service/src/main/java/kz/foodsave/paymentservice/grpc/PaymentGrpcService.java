package kz.foodsave.paymentservice.grpc;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import kz.foodsave.paymentservice.application.PaymentService;
import kz.foodsave.paymentservice.domain.Payment;
import kz.foodsave.proto.payment.GetPaymentRequest;
import kz.foodsave.proto.payment.InitiateRequest;
import kz.foodsave.proto.payment.PaymentResponse;
import kz.foodsave.proto.payment.PaymentServiceGrpc;
import kz.foodsave.proto.payment.RefundRequest;
import kz.foodsave.proto.payment.RefundResponse;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@Component
public class PaymentGrpcService extends PaymentServiceGrpc.PaymentServiceImplBase {

    private static final BigDecimal CENTS = new BigDecimal("100");

    private final PaymentService service;

    public PaymentGrpcService(PaymentService service) {
        this.service = service;
    }

    /**
     * Внутренний вызов от order-service сразу после резервации бокса.
     * Покупатель здесь не аутентифицирован по JWT — customer_id приходит от
     * order-service, который уже проверил токен. Наружу этот порт не публикуется.
     */
    @Override
    public void initiatePayment(InitiateRequest req, StreamObserver<PaymentResponse> obs) {
        try {
            if (req.getPartnerId().isBlank()) {
                obs.onError(Status.INVALID_ARGUMENT
                        .withDescription("partner_id is required").asRuntimeException());
                return;
            }
            BigDecimal amount = new BigDecimal(req.getAmountCents()).divide(CENTS, 2, RoundingMode.HALF_UP);
            Payment.PaymentMethod method = Payment.PaymentMethod.CARD;
            if (req.getPaymentMethod() != null && !req.getPaymentMethod().isBlank()) {
                try {
                    method = Payment.PaymentMethod.valueOf(req.getPaymentMethod().trim().toUpperCase());
                } catch (IllegalArgumentException ignored) {
                }
            }
            PaymentService.InitiateOutcome out = service.initiate(new PaymentService.InitiateInput(
                    UUID.fromString(req.getOrderId()),
                    UUID.fromString(req.getCustomerId()),
                    UUID.fromString(req.getPartnerId()),
                    amount,
                    emptyToNull(req.getCustomerEmail()),
                    emptyToNull(req.getCustomerIp()),
                    method,
                    null,
                    req.getSaveCard()));
            obs.onNext(toProto(out.payment()));
            obs.onCompleted();
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        } catch (FoodSaveException e) {
            obs.onError(Status.FAILED_PRECONDITION.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            obs.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    private static String emptyToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    @Override
    public void getPayment(GetPaymentRequest req, StreamObserver<PaymentResponse> obs) {
        try {
            Payment p = service.byId(UUID.fromString(req.getId()));
            obs.onNext(toProto(p));
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            obs.onError(Status.INVALID_ARGUMENT.asRuntimeException());
        }
    }

    @Override
    public void processRefund(RefundRequest req, StreamObserver<RefundResponse> obs) {
        try {
            BigDecimal amount = new BigDecimal(req.getAmountCents()).divide(CENTS, 2, RoundingMode.HALF_UP);
            PaymentService.RefundOutcome r = service.refund(
                    UUID.fromString(req.getPaymentId()), amount, req.getReason());
            obs.onNext(RefundResponse.newBuilder()
                    .setSuccess(true)
                    .setRefundId(r.gatewayRefundId() == null ? "" : r.gatewayRefundId())
                    .build());
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (FoodSaveException e) {
            obs.onError(Status.FAILED_PRECONDITION.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            obs.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void reinstateCashPayment(kz.foodsave.proto.payment.ReinstateRequest req, StreamObserver<RefundResponse> obs) {
        try {
            service.reinstateCash(UUID.fromString(req.getPaymentId()), req.getReason());
            obs.onNext(RefundResponse.newBuilder().setSuccess(true).build());
            obs.onCompleted();
        } catch (NotFoundException e) {
            obs.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (FoodSaveException e) {
            obs.onError(Status.FAILED_PRECONDITION.withDescription(e.getMessage()).asRuntimeException());
        } catch (Exception e) {
            obs.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    private PaymentResponse toProto(Payment p) {
        long cents = p.getAmount() == null ? 0L
                : p.getAmount().movePointRight(2).longValueExact();
        return PaymentResponse.newBuilder()
                .setId(p.getId().toString())
                .setOrderId(p.getOrderId().toString())
                .setAmountCents(cents)
                .setStatus(p.getStatus().name())
                .setPaymentUrl(p.getRedirectUrl() == null ? "" : p.getRedirectUrl())
                .setGatewayPaymentId(p.getGatewayTransactionId() == null ? "" : p.getGatewayTransactionId())
                .build();
    }
}
