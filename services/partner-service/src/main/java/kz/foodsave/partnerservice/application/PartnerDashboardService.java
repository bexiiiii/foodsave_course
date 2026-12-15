package kz.foodsave.partnerservice.application;

import com.google.protobuf.Timestamp;
import kz.foodsave.partnerservice.grpc.DashboardGrpcClients;
import kz.foodsave.proto.analytics.PartnerActivityRequest;
import kz.foodsave.proto.analytics.PartnerActivityResponse;
import kz.foodsave.proto.box.BoxResponse;
import kz.foodsave.proto.box.GetBoxesByPartnerRequest;
import kz.foodsave.proto.order.GetOrdersByPartnerRequest;
import kz.foodsave.proto.order.OrderResponse;
import kz.foodsave.proto.order.OrderStatus;
import kz.foodsave.proto.order.OrdersResponse;
import kz.foodsave.proto.review.PartnerRatingRequest;
import kz.foodsave.proto.review.PartnerRatingResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * Production-grade агрегация для /partners/me/dashboard.
 *
 * Параллельные gRPC вызовы через 3 CompletableFuture с timeout 200ms каждый.
 * Если один сервис тормозит — соответствующий widget возвращается с нулями,
 * а не блокирует весь dashboard.
 */
@Service
public class PartnerDashboardService {

    private static final Logger log = LoggerFactory.getLogger(PartnerDashboardService.class);
    private static final long PER_CALL_TIMEOUT_MS = 200;
    private static final BigDecimal CENTS = new BigDecimal("100");

    private final DashboardGrpcClients grpc;
    private final ExecutorService executor;

    public PartnerDashboardService(DashboardGrpcClients grpc) {
        this.grpc = grpc;
        // Virtual threads (Java 21) — дёшево, любой блокирующий gRPC скейлится без проблем
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
    }

    public record TodayMetrics(int total, int pending, int ready, int completed,
                               BigDecimal revenue, BigDecimal avgOrderValue) {}
    public record BoxesWidget(int active, int soldOut) {}
    public record ReviewsWidget(BigDecimal currentRating, long reviewCount) {}
    public record ActivityWidget(String tier, long orders, double growthPct) {}

    public DashboardData fetch(UUID partnerId) {
        CompletableFuture<TodayMetrics> ordersFut = CompletableFuture.supplyAsync(
                () -> fetchTodayOrders(partnerId), executor);
        CompletableFuture<BoxesWidget> boxesFut = CompletableFuture.supplyAsync(
                () -> fetchBoxes(partnerId), executor);
        CompletableFuture<ReviewsWidget> reviewsFut = CompletableFuture.supplyAsync(
                () -> fetchRating(partnerId), executor);
        CompletableFuture<ActivityWidget> activityFut = CompletableFuture.supplyAsync(
                () -> fetchActivity(partnerId), executor);

        TodayMetrics today = awaitOrFallback(ordersFut,
                new TodayMetrics(0, 0, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO), "orders");
        BoxesWidget boxes = awaitOrFallback(boxesFut, new BoxesWidget(0, 0), "boxes");
        ReviewsWidget reviews = awaitOrFallback(reviewsFut,
                new ReviewsWidget(BigDecimal.ZERO, 0), "reviews");
        ActivityWidget activity = awaitOrFallback(activityFut,
                new ActivityWidget("UNKNOWN", 0, 0.0), "activity");

        return new DashboardData(today, boxes, reviews, activity);
    }

    public record DashboardData(TodayMetrics today, BoxesWidget boxes, ReviewsWidget reviews, ActivityWidget activity) {}

    // ────────────────────────── fetchers ──────────────────────────

    private TodayMetrics fetchTodayOrders(UUID partnerId) {
        Instant startOfDay = LocalDate.now(ZoneId.of("Asia/Almaty"))
                .atStartOfDay(ZoneId.of("Asia/Almaty")).toInstant();
        Timestamp fromTs = Timestamp.newBuilder().setSeconds(startOfDay.getEpochSecond()).build();

        OrdersResponse resp = grpc.order()
                .withDeadlineAfter(PER_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .getOrdersByPartner(GetOrdersByPartnerRequest.newBuilder()
                        .setPartnerId(partnerId.toString())
                        .setFrom(fromTs)
                        .build());

        List<OrderResponse> orders = resp.getOrdersList();
        int total = orders.size();
        int pending = countByStatus(orders, OrderStatus.PENDING, OrderStatus.CONFIRMED);
        int ready = countByStatus(orders, OrderStatus.READY);
        int completed = countByStatus(orders, OrderStatus.COMPLETED);

        long revenueCents = orders.stream()
                .filter(o -> o.getStatus() == OrderStatus.COMPLETED
                        || o.getStatus() == OrderStatus.READY
                        || o.getStatus() == OrderStatus.CONFIRMED)
                .mapToLong(OrderResponse::getTotalAmountCents)
                .sum();
        BigDecimal revenue = new BigDecimal(revenueCents).divide(CENTS, 2, RoundingMode.HALF_UP);
        BigDecimal aov = total == 0 ? BigDecimal.ZERO
                : revenue.divide(new BigDecimal(total), 2, RoundingMode.HALF_UP);

        return new TodayMetrics(total, pending, ready, completed, revenue, aov);
    }

    private BoxesWidget fetchBoxes(UUID partnerId) {
        var resp = grpc.box()
                .withDeadlineAfter(PER_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .getBoxesByPartner(GetBoxesByPartnerRequest.newBuilder()
                        .setPartnerId(partnerId.toString())
                        .setIncludeUnavailable(false)
                        .build());
        var byStatus = resp.getBoxesList().stream()
                .collect(Collectors.groupingBy(BoxResponse::getStatus, Collectors.counting()));
        int active = byStatus.getOrDefault("AVAILABLE", 0L).intValue();
        int soldOut = byStatus.getOrDefault("SOLD_OUT", 0L).intValue();
        return new BoxesWidget(active, soldOut);
    }

    private ReviewsWidget fetchRating(UUID partnerId) {
        PartnerRatingResponse r = grpc.review()
                .withDeadlineAfter(PER_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .getPartnerRating(PartnerRatingRequest.newBuilder()
                        .setPartnerId(partnerId.toString())
                        .build());
        BigDecimal avg = BigDecimal.valueOf(r.getAvgRating()).setScale(2, RoundingMode.HALF_UP);
        return new ReviewsWidget(avg, r.getCount());
    }

    private ActivityWidget fetchActivity(UUID partnerId) {
        PartnerActivityResponse r = grpc.analytics()
                .withDeadlineAfter(PER_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .getPartnerActivity(PartnerActivityRequest.newBuilder()
                        .setPartnerId(partnerId.toString())
                        .setDays(30)
                        .build());
        return new ActivityWidget(r.getTier(), r.getOrders(), r.getGrowthPct());
    }

    private static int countByStatus(List<OrderResponse> orders, OrderStatus... wanted) {
        int n = 0;
        for (OrderResponse o : orders) {
            for (OrderStatus w : wanted) if (o.getStatus() == w) { n++; break; }
        }
        return n;
    }

    private <T> T awaitOrFallback(CompletableFuture<T> fut, T fallback, String name) {
        try {
            return fut.get(PER_CALL_TIMEOUT_MS + 50, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.warn("dashboard {} timed out, using fallback", name);
            fut.cancel(true);
            return fallback;
        } catch (Exception e) {
            log.warn("dashboard {} failed: {}", name, e.getMessage());
            return fallback;
        }
    }
}
