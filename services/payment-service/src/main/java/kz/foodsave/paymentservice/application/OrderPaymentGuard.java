package kz.foodsave.paymentservice.application;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import kz.foodsave.paymentservice.grpc.PaymentGrpcClients;
import kz.foodsave.proto.order.GetOrderRequest;
import kz.foodsave.proto.order.OrderResponse;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Платёж из приложения (REST /payments/initiate) создаётся только для своего
 * заказа и на его настоящую сумму. Без этой проверки покупатель
 * мог прислать любой orderId/partnerId/amount: наличный «платёж» сразу
 * проводился и вешал на чужого партнёра комиссионный долг.
 * Статус заказа не проверяем: повторный вызов для уже оплаченного заказа
 * по-прежнему возвращает существующий платёж (идемпотентность по orderId).
 */
@Component
public class OrderPaymentGuard {

    private final PaymentGrpcClients grpc;

    public OrderPaymentGuard(PaymentGrpcClients grpc) {
        this.grpc = grpc;
    }

    public void verify(UUID orderId, UUID customerId, UUID partnerId, BigDecimal amount) {
        OrderResponse order;
        try {
            order = grpc.order().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getOrder(GetOrderRequest.newBuilder().setId(orderId.toString()).build());
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) throw new NotFoundException("Order", orderId.toString());
            throw new FoodSaveException("ORDER_UNAVAILABLE", "Не удалось проверить заказ, попробуйте ещё раз");
        }
        // Чужой заказ — тот же ответ, что и несуществующий: не раскрываем, что он есть.
        if (!customerId.toString().equals(order.getCustomerId())) throw new NotFoundException("Order", orderId.toString());
        if (!partnerId.toString().equals(order.getPartnerId())
                || BigDecimal.valueOf(order.getTotalAmountCents(), 2).compareTo(amount) != 0) {
            throw new FoodSaveException("PAYMENT_MISMATCH", "Сумма или заведение не совпадают с заказом");
        }
    }
}
