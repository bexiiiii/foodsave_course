package kz.foodsave.orderservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrderStatusHistoryRepository extends JpaRepository<OrderStatusHistory, UUID> {

    /** Таймлайн заказа в порядке переходов — для карточки заказа (индекс ix_order_status_history_order). */
    List<OrderStatusHistory> findByOrderIdOrderByOccurredAtAsc(UUID orderId);
}
