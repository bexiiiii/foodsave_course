package kz.foodsave.adminplatform.messaging;

import kz.foodsave.adminplatform.application.IntegrationStatusService;
import kz.foodsave.adminplatform.config.LiveOpsTopology;
import kz.foodsave.shared.domain.event.FoodSaveEvent;
import kz.foodsave.shared.realtime.RealtimePublisher;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;

/**
 * Транслирует доменные события в STOMP-ленту Live Operations + обновляет статус интеграций.
 * Держит ring-buffer последних событий — GET /admin/live-ops/recent для первичной отрисовки борда.
 */
@Component
public class LiveOpsBridge {

    private static final int BUFFER_SIZE = 100;

    private final RealtimePublisher realtime;
    private final IntegrationStatusService integrations;
    private final java.util.concurrent.ConcurrentLinkedDeque<Map<String, Object>> recent =
            new java.util.concurrent.ConcurrentLinkedDeque<>();

    public LiveOpsBridge(RealtimePublisher realtime, IntegrationStatusService integrations) {
        this.realtime = realtime;
        this.integrations = integrations;
    }

    private void emit(String type, Object payload) {
        Map<String, Object> event = Map.of("type", type, "at", Instant.now().toString(),
                "payload", payload == null ? Map.of() : payload);
        recent.addFirst(event);
        while (recent.size() > BUFFER_SIZE) recent.pollLast();
        realtime.toAdminLiveOps(event);
    }

    /** Последние события (новые первыми) для первичной загрузки Live Ops. */
    public java.util.List<Map<String, Object>> recentEvents(int limit) {
        return recent.stream().limit(Math.max(1, Math.min(limit, BUFFER_SIZE))).toList();
    }

    @RabbitListener(queues = LiveOpsTopology.Q_ORDER_CREATED)
    public void onOrderCreated(FoodSaveEvent<Object> e) {
        emit("ORDER_CREATED", e.payload());
    }

    @RabbitListener(queues = LiveOpsTopology.Q_ORDER_CANCELLED)
    public void onOrderCancelled(FoodSaveEvent<Object> e) {
        emit("ORDER_CANCELLED", e.payload());
    }

    @RabbitListener(queues = LiveOpsTopology.Q_PAYMENT_FAILED)
    public void onPaymentFailed(FoodSaveEvent<Object> e) {
        emit("PAYMENT_FAILED", e.payload());
        integrations.upsert("PAYMENT", "paylink", "DEGRADED", "recent payment failure");
    }
}
