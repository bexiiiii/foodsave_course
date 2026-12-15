package kz.foodsave.orderservice.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import kz.foodsave.orderservice.domain.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.concurrent.TimeUnit;

/**
 * Бизнес-метрики order-service для Prometheus/Grafana.
 *
 * Все экспортируются через {@code /actuator/prometheus}:
 *   orders_created_total{status="pending"}
 *   orders_completed_total
 *   orders_cancelled_total{reason="..."}
 *   orders_revenue_kzt_total
 *   orders_create_duration_seconds (histogram)
 *   orders_validation_failed_total{reason="..."}
 */
@Component
public class OrderMetrics {

    private final MeterRegistry registry;
    private final Counter ordersCreated;
    private final Counter ordersCompleted;
    private final Counter ordersCancelled;
    private final Counter validationFailed;
    private final Timer createTimer;

    public OrderMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.ordersCreated = Counter.builder("orders_created_total")
                .description("Total orders created")
                .register(registry);
        this.ordersCompleted = Counter.builder("orders_completed_total")
                .description("Total orders completed (code validated)")
                .register(registry);
        this.ordersCancelled = Counter.builder("orders_cancelled_total")
                .description("Total orders cancelled")
                .register(registry);
        this.validationFailed = Counter.builder("orders_validation_failed_total")
                .description("Failed order code validation attempts")
                .register(registry);
        this.createTimer = Timer.builder("orders_create_duration_seconds")
                .description("Order create end-to-end duration (incl. gRPC to box/partner/commission)")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);
    }

    public void onCreated(Order o) {
        ordersCreated.increment();
        BigDecimal amt = o.getTotalAmount() == null ? BigDecimal.ZERO : o.getTotalAmount();
        registry.counter("orders_revenue_kzt_total",
                Tags.of("partner_id", o.getPartnerId().toString()))
                .increment(amt.doubleValue());
    }

    public void onCompleted(Order o) {
        ordersCompleted.increment();
    }

    public void onCancelled(Order o, String reason) {
        registry.counter("orders_cancelled_total",
                Tags.of("reason", reason == null ? "unknown" : reason))
                .increment();
    }

    public void onValidationFailed(String reason) {
        registry.counter("orders_validation_failed_total",
                Tags.of("reason", reason == null ? "unknown" : reason))
                .increment();
    }

    public Timer.Sample startCreate() {
        return Timer.start(registry);
    }

    public void stopCreate(Timer.Sample sample, String outcome) {
        sample.stop(Timer.builder("orders_create_duration_seconds")
                .tags("outcome", outcome)
                .register(registry));
    }
}
