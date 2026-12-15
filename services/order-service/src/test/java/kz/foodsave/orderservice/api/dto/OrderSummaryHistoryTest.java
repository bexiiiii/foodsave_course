package kz.foodsave.orderservice.api.dto;

import kz.foodsave.orderservice.domain.Order;
import kz.foodsave.orderservice.domain.OrderStatus;
import kz.foodsave.orderservice.domain.OrderStatusHistory;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Таймлайн заказа строится из order_status_history, а не угадывается по updatedAt. */
class OrderSummaryHistoryTest {

    private static Order order() {
        Instant start = Instant.now().plusSeconds(3600);
        return new Order(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), 1,
                new BigDecimal("1000.00"), new BigDecimal("850.00"), new BigDecimal("150.00"),
                new BigDecimal("15.00"), start, start.plusSeconds(3600), "ru");
    }

    @Test
    void readyAndConfirmedComeFromHistory() {
        Order o = order();
        List<OrderStatusHistory> history = List.of(
                new OrderStatusHistory(o.getId(), null, OrderStatus.PENDING, "SYSTEM", "CREATED"),
                new OrderStatusHistory(o.getId(), OrderStatus.PENDING, OrderStatus.CONFIRMED, "SYSTEM", "PAYMENT_CONFIRMED"),
                new OrderStatusHistory(o.getId(), OrderStatus.CONFIRMED, OrderStatus.READY, "PARTNER", null));

        var phases = OrderDtos.OrderSummaryResponse.phasesFromHistory(o, history);

        assertThat(phases).extracting(OrderDtos.OrderSummaryResponse.StatusPhase::status)
                .containsExactly(OrderStatus.PENDING, OrderStatus.CONFIRMED, OrderStatus.READY);
        assertThat(phases.get(2).at()).isEqualTo(history.get(2).getOccurredAt());
    }

    @Test
    void historyWithoutCreationRowFallsBackToLegacyTimeline() {
        Order o = order();
        List<OrderStatusHistory> history = List.of(
                new OrderStatusHistory(o.getId(), OrderStatus.CONFIRMED, OrderStatus.READY, "PARTNER", null));

        assertThat(OrderDtos.OrderSummaryResponse.phasesFromHistory(o, history)).isNull();
        assertThat(OrderDtos.OrderSummaryResponse.from(o, history).statusHistory())
                .extracting(OrderDtos.OrderSummaryResponse.StatusPhase::status)
                .containsExactly(OrderStatus.PENDING);
    }
}
