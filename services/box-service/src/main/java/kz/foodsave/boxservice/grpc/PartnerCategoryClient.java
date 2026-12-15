package kz.foodsave.boxservice.grpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kz.foodsave.proto.partner.CategorySlugsRequest;
import kz.foodsave.proto.partner.ClosedPartnersRequest;
import kz.foodsave.proto.partner.PartnerCategoriesResponse;
import kz.foodsave.proto.partner.PartnerIdsRequest;
import kz.foodsave.proto.partner.PartnerIdsResponse;
import kz.foodsave.proto.partner.PartnerServiceGrpc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Категории заведений для фильтров и фасетов поиска.
 *
 * <p>Раньше box-service брал их SQL-запросом к {@code partners.partner_categories}.
 * У сервисов разные базы, так что запрос всегда падал с
 * {@code relation "partners.partner_categories" does not exist} — фасеты
 * отдавали 500, а фильтр по категории ронял поиск. Теперь данные идут по gRPC.</p>
 */
@Component
public class PartnerCategoryClient {

    private static final Logger log = LoggerFactory.getLogger(PartnerCategoryClient.class);
    private static final int DEADLINE_SECONDS = 3;

    private final String target;
    private ManagedChannel channel;
    private PartnerServiceGrpc.PartnerServiceBlockingStub stub;

    public PartnerCategoryClient(@Value("${foodsave.grpc.client.partner:localhost:9083}") String target) {
        this.target = target;
    }

    @PostConstruct
    void init() {
        this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext().build();
        this.stub = PartnerServiceGrpc.newBlockingStub(channel);
    }

    /**
     * Категории по заведениям. Недоступность partner-service не должна ронять поиск —
     * в этом случае фасет категорий просто пустой.
     */
    public Map<UUID, List<String>> categoriesOf(Collection<UUID> partnerIds) {
        if (partnerIds.isEmpty()) return Map.of();
        try {
            PartnerIdsRequest.Builder req = PartnerIdsRequest.newBuilder();
            for (UUID id : partnerIds) req.addPartnerIds(id.toString());

            PartnerCategoriesResponse response = stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .getPartnerCategories(req.build());

            Map<UUID, List<String>> out = new LinkedHashMap<>();
            response.getPartnersList().forEach(entry ->
                    out.put(UUID.fromString(entry.getPartnerId()), new ArrayList<>(entry.getCategorySlugsList())));
            return out;
        } catch (Exception e) {
            log.warn("partner categories lookup failed: {}", e.getMessage());
            return Map.of();
        }
    }

    /**
     * Заведения выбранных категорий.
     *
     * @return {@code null}, если partner-service недоступен — вызывающий должен
     *         отличать «нет подходящих заведений» от «не смогли проверить».
     */
    public List<UUID> partnersInCategories(Collection<String> slugs) {
        if (slugs.isEmpty()) return List.of();
        try {
            CategorySlugsRequest.Builder req = CategorySlugsRequest.newBuilder();
            slugs.forEach(req::addCategorySlugs);

            PartnerIdsResponse response = stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .getPartnerIdsByCategories(req.build());

            List<UUID> ids = new ArrayList<>(response.getPartnerIdsCount());
            for (String raw : response.getPartnerIdsList()) ids.add(UUID.fromString(raw));
            return ids;
        } catch (Exception e) {
            log.warn("partner lookup by categories failed: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Заведения, закрытые прямо сейчас. Пустой список при недоступности partner-service:
     * лучше показать бокс закрытого заведения, чем отдать пустой каталог.
     */
    public List<UUID> closedPartners(Collection<UUID> partnerIds) {
        if (partnerIds.isEmpty()) return List.of();
        // Часы работы меняются редко: минута кэша снимает gRPC с каждого запроса ленты.
        long now = System.currentTimeMillis();
        List<UUID> closed = new ArrayList<>();
        List<UUID> missing = new ArrayList<>();
        for (UUID id : new java.util.LinkedHashSet<>(partnerIds)) {
            CachedClosed c = closedCache.get(id);
            if (c != null && now - c.loadedAtMillis() < CLOSED_TTL_MILLIS) {
                if (c.closed()) closed.add(id);
            } else {
                missing.add(id);
            }
        }
        if (missing.isEmpty()) return closed;
        try {
            ClosedPartnersRequest.Builder req = ClosedPartnersRequest.newBuilder();
            for (UUID id : missing) req.addPartnerIds(id.toString());

            PartnerIdsResponse response = stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .getClosedPartnerIds(req.build());

            java.util.Set<UUID> nowClosed = new java.util.HashSet<>();
            for (String raw : response.getPartnerIdsList()) nowClosed.add(UUID.fromString(raw));
            for (UUID id : missing) closedCache.put(id, new CachedClosed(nowClosed.contains(id), now));
            closed.addAll(nowClosed);
            return closed;
        } catch (Exception e) {
            log.warn("closed partners lookup failed: {}", e.getMessage());
            return closed;
        }
    }

    private static final long CLOSED_TTL_MILLIS = 60_000;
    private record CachedClosed(boolean closed, long loadedAtMillis) {}
    private final java.util.concurrent.ConcurrentHashMap<UUID, CachedClosed> closedCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Что нужно карточке бокса о заведении: имя, точка выдачи, логотип. */
    public record PartnerInfo(UUID id, String name, Double latitude, Double longitude,
                              String address, String logoUrl) {
        public boolean hasLocation() { return latitude != null && longitude != null; }
    }

    private record CachedInfo(PartnerInfo info, long loadedAtMillis) {}

    /** Адрес и название меняются редко; минуты кэша хватает, чтобы лента не дёргала partner-service. */
    private static final long INFO_TTL_MILLIS = 60_000;
    private final java.util.concurrent.ConcurrentHashMap<UUID, CachedInfo> infoCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Карточки заведений по id. Кого не удалось получить — просто нет в ответе:
     * бокс покажется без адреса, но покажется.
     */
    public Map<UUID, PartnerInfo> infoOf(Collection<UUID> partnerIds) {
        Map<UUID, PartnerInfo> out = new LinkedHashMap<>();
        long now = System.currentTimeMillis();
        for (UUID id : new java.util.LinkedHashSet<>(partnerIds)) {
            CachedInfo cached = infoCache.get(id);
            if (cached != null && now - cached.loadedAtMillis() < INFO_TTL_MILLIS) {
                out.put(id, cached.info());
                continue;
            }
            try {
                var p = stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                        .getPartner(kz.foodsave.proto.partner.GetPartnerRequest.newBuilder()
                                .setId(id.toString()).build());
                boolean located = p.getLatitude() != 0 || p.getLongitude() != 0;
                PartnerInfo info = new PartnerInfo(id, blankToNull(p.getName()),
                        located ? p.getLatitude() : null, located ? p.getLongitude() : null,
                        blankToNull(p.getAddress()), blankToNull(p.getLogoUrl()));
                infoCache.put(id, new CachedInfo(info, now));
                out.put(id, info);
            } catch (Exception e) {
                log.warn("partner {} lookup failed: {}", id, e.getMessage());
                if (cached != null) out.put(id, cached.info());
            }
        }
        return out;
    }

    /**
     * График заведения по дням недели ISO. Недоступность partner-service не мешает
     * создать бокс: график просто неизвестен, окно выдачи остаётся как прислали.
     */
    public Map<Integer, kz.foodsave.boxservice.application.PickupWindowExtension.Day> hoursOf(UUID partnerId) {
        try {
            var response = stub.withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .getPartnerHours(kz.foodsave.proto.partner.GetPartnerRequest.newBuilder()
                            .setId(partnerId.toString()).build());
            Map<Integer, kz.foodsave.boxservice.application.PickupWindowExtension.Day> out = new LinkedHashMap<>();
            for (var d : response.getDaysList()) {
                out.put(d.getDayOfWeek(), new kz.foodsave.boxservice.application.PickupWindowExtension.Day(
                        d.getWorking(),
                        d.getOpenTime().isBlank() ? null : java.time.LocalTime.parse(d.getOpenTime()),
                        d.getCloseTime().isBlank() ? null : java.time.LocalTime.parse(d.getCloseTime())));
            }
            return out;
        } catch (Exception e) {
            log.warn("partner {} hours lookup failed: {}", partnerId, e.getMessage());
            return Map.of();
        }
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s; }

    @PreDestroy
    void shutdown() {
        if (channel == null) return;
        try {
            channel.shutdown().awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
