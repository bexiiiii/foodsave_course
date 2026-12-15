package kz.foodsave.userservice.application;

import com.fasterxml.jackson.databind.JsonNode;
import kz.foodsave.userservice.domain.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Город по координатам устройства.
 *
 * <p>Приложение присылает в PUT /me/location только широту и долготу, без
 * cityId, поэтому у покупателей город почти всегда был пустым и админская
 * карта относила всех к «городу не назначен». Берём ближайший активный город
 * из geo-service (его публичный справочник с центрами) в пределах
 * {@link #MAX_DISTANCE_KM}; дальше — честно оставляем без города.</p>
 */
@Service
public class CityResolver {

    private static final Logger log = LoggerFactory.getLogger(CityResolver.class);
    static final double MAX_DISTANCE_KM = 80;
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    record CityCenter(UUID id, double lat, double lng) {}

    private final RestClient http;
    private final UserAccountRepository users;
    private final TransactionTemplate tx;
    private volatile List<CityCenter> cache = List.of();
    private volatile Instant loadedAt = Instant.EPOCH;

    public CityResolver(@Value("${foodsave.geo.url:http://partner-service:8083}") String geoUrl,
                        UserAccountRepository users, TransactionTemplate tx) {
        this.http = RestClient.builder().baseUrl(geoUrl).build();
        this.users = users;
        this.tx = tx;
    }

    /** Ближайший город или пусто, если справочник недоступен или точка далеко от всех. */
    public Optional<UUID> nearest(BigDecimal lat, BigDecimal lng) {
        if (lat == null || lng == null) return Optional.empty();
        return nearest(centers(), lat.doubleValue(), lng.doubleValue());
    }

    static Optional<UUID> nearest(List<CityCenter> cities, double lat, double lng) {
        CityCenter best = null;
        double bestKm = Double.MAX_VALUE;
        for (CityCenter c : cities) {
            double km = haversineKm(lat, lng, c.lat(), c.lng());
            if (km < bestKm) { bestKm = km; best = c; }
        }
        return best != null && bestKm <= MAX_DISTANCE_KM ? Optional.of(best.id()) : Optional.empty();
    }

    static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private List<CityCenter> centers() {
        if (!cache.isEmpty() && Instant.now().isBefore(loadedAt.plus(TTL))) return cache;
        try {
            // Строкой и своим ObjectMapper: конвертеры RestClient здесь не знают JsonNode.
            String raw = http.get().uri("/api/v1/geo/cities").retrieve().body(String.class);
            JsonNode body = raw == null ? null : JSON.readTree(raw);
            List<CityCenter> out = new ArrayList<>();
            if (body != null) {
                for (JsonNode c : body) {
                    if (!c.path("active").asBoolean(true)) continue;
                    JsonNode lat = c.get("centerLatitude");
                    JsonNode lng = c.get("centerLongitude");
                    if (lat == null || lng == null || lat.isNull() || lng.isNull()) continue;
                    out.add(new CityCenter(UUID.fromString(c.path("id").asText()), lat.asDouble(), lng.asDouble()));
                }
            }
            cache = List.copyOf(out);
            loadedAt = Instant.now();
        } catch (Exception e) {
            // Справочник недоступен — координаты всё равно сохраняем, город допишет backfill.
            log.warn("cannot load city centers: {}", e.getMessage());
        }
        return cache;
    }

    /**
     * Разово проставляет город тем, у кого координаты уже сохранены, а города нет:
     * до этой правки сервер город не определял вовсе.
     */
    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void backfill() {
        List<CityCenter> cities = centers();
        if (cities.isEmpty()) return;
        int[] updated = {0};
        tx.executeWithoutResult(s -> users.findAll().forEach(u -> {
            if (u.getLastCityId() != null || u.getLastLatitude() == null || u.getLastLongitude() == null) return;
            nearest(cities, u.getLastLatitude().doubleValue(), u.getLastLongitude().doubleValue())
                    .ifPresent(city -> { u.assignCity(city); updated[0]++; });
        }));
        if (updated[0] > 0) log.info("assigned city to {} users from saved coordinates", updated[0]);
    }
}
