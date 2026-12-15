package kz.foodsave.notificationservice.peak;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.box.BoxServiceGrpc;
import kz.foodsave.proto.box.BoxTitlesRequest;
import kz.foodsave.proto.order.CustomerOrderHistoryRequest;
import kz.foodsave.proto.order.OrderServiceGrpc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Что подборке нужно сверх {@link kz.foodsave.notificationservice.grpc.NeighbourClients}:
 * история заказов (order-service) и категории прошлых боксов (box-service).
 * Сбой — пустой ответ: подборка уйдёт, просто без этого яруса очков.
 */
@Component
public class PeakDigestClients {

    private static final Logger log = LoggerFactory.getLogger(PeakDigestClients.class);
    static final int HISTORY_BATCH = 500;
    static final int TITLES_BATCH = 200;
    static final int HISTORY_DAYS = 180;

    private final ManagedChannel orderChannel;
    private final ManagedChannel boxChannel;
    private final OrderServiceGrpc.OrderServiceBlockingStub orders;
    private final BoxServiceGrpc.BoxServiceBlockingStub boxes;

    public PeakDigestClients(@Value("${foodsave.grpc.client.order:localhost:9087}") String orderTarget,
                             @Value("${foodsave.grpc.client.box:localhost:9086}") String boxTarget) {
        this.orderChannel = ManagedChannelBuilder.forTarget(orderTarget).usePlaintext().build();
        this.boxChannel = ManagedChannelBuilder.forTarget(boxTarget).usePlaintext().build();
        this.orders = OrderServiceGrpc.newBlockingStub(orderChannel);
        this.boxes = BoxServiceGrpc.newBlockingStub(boxChannel);
    }

    /** Прошлые заказы покупателя: заведения с числом заказов и последние боксы. */
    public record History(Map<String, Integer> partners, List<String> recentBoxIds) {
        public static final History EMPTY = new History(Map.of(), List.of());
    }

    public Map<UUID, History> orderHistory(Collection<UUID> customers) {
        Map<UUID, History> out = new HashMap<>();
        List<UUID> all = new ArrayList<>(customers);
        for (int i = 0; i < all.size(); i += HISTORY_BATCH) {
            var req = CustomerOrderHistoryRequest.newBuilder().setDays(HISTORY_DAYS);
            all.subList(i, Math.min(i + HISTORY_BATCH, all.size())).forEach(u -> req.addCustomerIds(u.toString()));
            try {
                orders.withDeadlineAfter(10, TimeUnit.SECONDS).getCustomerOrderHistory(req.build())
                        .getCustomersList().forEach(c -> {
                            Map<String, Integer> partners = new HashMap<>();
                            c.getPartnersList().forEach(p -> partners.merge(p.getPartnerId(), p.getOrders(), Integer::sum));
                            out.put(UUID.fromString(c.getCustomerId()),
                                    new History(Map.copyOf(partners), List.copyOf(c.getRecentBoxIdsList())));
                        });
            } catch (Exception e) {
                log.warn("order history unavailable (batch {}): {}", i / HISTORY_BATCH, e.getMessage());
            }
        }
        return out;
    }

    /** Название бокса по id (в том числе уже снятого с продажи). Пусто — box-service не ответил. */
    public java.util.Optional<String> boxTitle(String boxId) {
        if (boxId == null || boxId.isBlank()) return java.util.Optional.empty();
        try {
            return boxes.withDeadlineAfter(5, TimeUnit.SECONDS)
                    .getBoxTitles(BoxTitlesRequest.newBuilder().addBoxIds(boxId).build()).getTitlesList().stream()
                    .map(t -> t.getTitle()).filter(t -> t != null && !t.isBlank()).findFirst();
        } catch (Exception e) {
            log.warn("box title for {} unavailable: {}", boxId, e.getMessage());
            return java.util.Optional.empty();
        }
    }

    /** Категории блюд боксов по id (в том числе уже снятых с продажи). */
    public Map<String, Set<String>> boxCategories(Collection<String> boxIds) {
        Map<String, Set<String>> out = new HashMap<>();
        List<String> all = new ArrayList<>(new HashSet<>(boxIds));
        for (int i = 0; i < all.size(); i += TITLES_BATCH) {
            var req = BoxTitlesRequest.newBuilder().addAllBoxIds(all.subList(i, Math.min(i + TITLES_BATCH, all.size())));
            try {
                boxes.withDeadlineAfter(10, TimeUnit.SECONDS).getBoxTitles(req.build()).getTitlesList()
                        .forEach(t -> out.put(t.getBoxId(), Set.copyOf(t.getFoodCategoriesList())));
            } catch (Exception e) {
                log.warn("box categories unavailable (batch {}): {}", i / TITLES_BATCH, e.getMessage());
            }
        }
        return out;
    }

    @PreDestroy
    void shutdown() {
        for (ManagedChannel ch : new ManagedChannel[]{orderChannel, boxChannel}) {
            try { ch.shutdown().awaitTermination(5, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }
}
