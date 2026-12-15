package kz.foodsave.paymentservice.application;

import io.grpc.Status;
import kz.foodsave.paymentservice.grpc.PaymentGrpcClients;
import kz.foodsave.proto.order.GetOrderRequest;
import kz.foodsave.proto.order.OrderResponse;
import kz.foodsave.proto.order.OrderServiceGrpc;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderPaymentGuardTest {

    private final UUID orderId = UUID.randomUUID();
    private final UUID customer = UUID.randomUUID();
    private final UUID partner = UUID.randomUUID();
    private final OrderServiceGrpc.OrderServiceBlockingStub stub = mock(OrderServiceGrpc.OrderServiceBlockingStub.class);
    private OrderPaymentGuard guard;

    @BeforeEach
    void setUp() {
        PaymentGrpcClients clients = mock(PaymentGrpcClients.class);
        when(clients.order()).thenReturn(stub);
        when(stub.withDeadlineAfter(anyLong(), any(TimeUnit.class))).thenReturn(stub);
        guard = new OrderPaymentGuard(clients);
    }

    private void orderIs(UUID owner, UUID partnerId, long cents) {
        when(stub.getOrder(any(GetOrderRequest.class))).thenReturn(OrderResponse.newBuilder()
                .setId(orderId.toString()).setCustomerId(owner.toString())
                .setPartnerId(partnerId.toString()).setTotalAmountCents(cents).build());
    }

    @Test
    void ownOrderWithMatchingPartnerAndAmountPasses() {
        orderIs(customer, partner, 150_000);
        assertThatCode(() -> guard.verify(orderId, customer, partner, new BigDecimal("1500.00"))).doesNotThrowAnyException();
        assertThatCode(() -> guard.verify(orderId, customer, partner, new BigDecimal("1500"))).doesNotThrowAnyException();
    }

    @Test
    void someoneElsesOrderLooksLikeMissing() {
        orderIs(UUID.randomUUID(), partner, 150_000);
        assertThatThrownBy(() -> guard.verify(orderId, customer, partner, new BigDecimal("1500")))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void wrongPartnerOrAmountIsRejected() {
        orderIs(customer, partner, 150_000);
        assertThatThrownBy(() -> guard.verify(orderId, customer, UUID.randomUUID(), new BigDecimal("1500")))
                .isInstanceOf(FoodSaveException.class).hasFieldOrPropertyWithValue("code", "PAYMENT_MISMATCH");
        assertThatThrownBy(() -> guard.verify(orderId, customer, partner, new BigDecimal("99999999")))
                .isInstanceOf(FoodSaveException.class).hasFieldOrPropertyWithValue("code", "PAYMENT_MISMATCH");
    }

    @Test
    void unknownOrderIsNotFound() {
        when(stub.getOrder(any(GetOrderRequest.class))).thenThrow(Status.NOT_FOUND.asRuntimeException());
        assertThatThrownBy(() -> guard.verify(orderId, customer, partner, BigDecimal.ONE))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void orderServiceDownFailsClosed() {
        when(stub.getOrder(any(GetOrderRequest.class))).thenThrow(Status.UNAVAILABLE.asRuntimeException());
        assertThatThrownBy(() -> guard.verify(orderId, customer, partner, BigDecimal.ONE))
                .isInstanceOf(FoodSaveException.class).hasFieldOrPropertyWithValue("code", "ORDER_UNAVAILABLE");
    }
}
