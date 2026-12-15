package kz.foodsave.orderservice.application;

import kz.foodsave.orderservice.domain.OrderRepository;
import kz.foodsave.orderservice.grpc.GrpcClients;
import kz.foodsave.proto.partner.GetPartnerRequest;
import kz.foodsave.proto.partner.PartnerResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Названия заведений и боксов для поиска заказов в админке.
 *
 * В заказе намеренно нет денормализованных названий, а поиска по имени в
 * partner/box-service по gRPC нет. Поэтому держим в памяти подписи всех
 * заведений и боксов, которые когда-либо встречались в заказах, и ищем по ним
 * id — дальше фильтр идёт обычным SQL по partner_id / box_id.
 *
 * Подписи догружаются не чаще раза в {@link #REFRESH_EVERY} (новые id) и
 * перечитываются целиком раз в {@link #FULL_RELOAD_EVERY} (переименования).
 * Недоступный сосед не роняет поиск: остаются последние известные подписи.
 */
@Component
public class AdminOrderLabels {

    private static final Logger log = LoggerFactory.getLogger(AdminOrderLabels.class);

    static final Duration REFRESH_EVERY = Duration.ofMinutes(2);
    static final Duration FULL_RELOAD_EVERY = Duration.ofMinutes(30);
    /** Сколько id максимум подставляем в IN — короткий запрос не должен раздувать SQL. */
    static final int MAX_MATCHES = 1000;
    private static final int BOX_BATCH = 200;

    private final OrderRepository repo;
    private final GrpcClients grpc;

    private final Map<UUID, String> partnerNames = new ConcurrentHashMap<>();
    private final Map<UUID, String> boxTitles = new ConcurrentHashMap<>();
    private volatile Instant lastRefresh = Instant.EPOCH;
    private volatile Instant lastFullReload = Instant.EPOCH;

    public AdminOrderLabels(OrderRepository repo, GrpcClients grpc) {
        this.repo = repo;
        this.grpc = grpc;
    }

    /** Заведения и боксы, в названии которых есть needle (без учёта регистра). */
    public record Matches(Set<UUID> partnerIds, Set<UUID> boxIds) {
        public boolean isEmpty() { return partnerIds.isEmpty() && boxIds.isEmpty(); }
    }

    public Matches find(String needle) {
        if (needle == null || needle.isBlank()) return new Matches(Set.of(), Set.of());
        refreshIfStale();
        return new Matches(matching(partnerNames, needle, MAX_MATCHES), matching(boxTitles, needle, MAX_MATCHES));
    }

    /**
     * Известные названия заведений по id — для отчётов админки (например, «Неявки»).
     * Берутся из того же кэша, что и поиск; неизвестный id просто не попадёт в ответ.
     */
    public Map<UUID, String> partnerNames(java.util.Collection<UUID> ids) {
        Map<UUID, String> out = new java.util.HashMap<>();
        if (ids == null || ids.isEmpty()) return out;
        refreshIfStale();
        for (UUID id : ids) {
            String name = id == null ? null : partnerNames.get(id);
            if (name != null) out.put(id, name);
        }
        return out;
    }

    static Set<UUID> matching(Map<UUID, String> labels, String needle, int limit) {
        String n = needle.trim().toLowerCase(Locale.ROOT);
        Set<UUID> out = new LinkedHashSet<>();
        if (n.isEmpty()) return out;
        for (var e : labels.entrySet()) {
            if (e.getValue() != null && e.getValue().toLowerCase(Locale.ROOT).contains(n)) {
                out.add(e.getKey());
                if (out.size() >= limit) break;
            }
        }
        return out;
    }

    private synchronized void refreshIfStale() {
        Instant now = Instant.now();
        if (now.isBefore(lastRefresh.plus(REFRESH_EVERY))) return;
        boolean full = !now.isBefore(lastFullReload.plus(FULL_RELOAD_EVERY));
        try {
            loadPartners(repo.distinctPartnerIds(), full);
            loadBoxes(repo.distinctBoxIds(), full);
            if (full) lastFullReload = now;
        } catch (Exception e) {
            log.warn("admin order labels refresh failed: {}", e.getMessage());
        }
        lastRefresh = now;
    }

    private void loadPartners(List<UUID> ids, boolean full) {
        for (UUID id : ids) {
            if (id == null || (!full && partnerNames.containsKey(id))) continue;
            try {
                PartnerResponse p = grpc.partner().withDeadlineAfter(2, TimeUnit.SECONDS)
                        .getPartner(GetPartnerRequest.newBuilder().setId(id.toString()).build());
                if (!p.getName().isBlank()) partnerNames.put(id, p.getName());
            } catch (io.grpc.StatusRuntimeException e) {
                if (e.getStatus().getCode() == io.grpc.Status.Code.NOT_FOUND) continue;
                // Сервис недоступен — не ждём таймаут на каждом из сотен id.
                log.warn("partner names for order search unavailable: {}", e.getStatus());
                return;
            }
        }
    }

    private void loadBoxes(List<UUID> ids, boolean full) {
        List<String> todo = ids.stream()
                .filter(id -> id != null && (full || !boxTitles.containsKey(id)))
                .map(UUID::toString)
                .toList();
        for (int i = 0; i < todo.size(); i += BOX_BATCH) {
            List<String> chunk = todo.subList(i, Math.min(todo.size(), i + BOX_BATCH));
            try {
                var response = grpc.box().withDeadlineAfter(5, TimeUnit.SECONDS)
                        .getBoxTitles(kz.foodsave.proto.box.BoxTitlesRequest.newBuilder()
                                .addAllBoxIds(chunk).build());
                for (var t : response.getTitlesList()) {
                    if (!t.getTitle().isBlank()) boxTitles.put(UUID.fromString(t.getBoxId()), t.getTitle());
                }
            } catch (Exception e) {
                log.warn("box titles for order search unavailable: {}", e.getMessage());
                return;
            }
        }
    }
}
