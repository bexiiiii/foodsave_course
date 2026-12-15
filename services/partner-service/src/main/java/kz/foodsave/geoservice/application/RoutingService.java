package kz.foodsave.geoservice.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.geoservice.api.dto.GeoDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Locale;

/**
 * Uses real routing when configured and a clearly marked straight-line
 * approximation otherwise. This lets mobile ship useful pickup context now
 * without pretending that an estimate is a turn-by-turn route.
 */
@Service
public class RoutingService {

    private static final Logger log = LoggerFactory.getLogger(RoutingService.class);
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);
    private static final String CACHE_PREFIX = "geo:route:";

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper = new ObjectMapper();
    private final RestClient carHttp;
    private final RestClient footHttp;
    private final boolean enabled;

    public RoutingService(StringRedisTemplate redis,
                          @Value("${foodsave.routing.enabled:false}") boolean enabled,
                          @Value("${foodsave.routing.base-url:}") String carBaseUrl,
                          @Value("${foodsave.routing.foot-base-url:}") String footBaseUrl) {
        this.redis = redis;
        this.enabled = enabled;
        this.carHttp = client(carBaseUrl);
        this.footHttp = client(footBaseUrl);
    }

    public GeoDtos.RouteResponse route(double fromLat, double fromLng, double toLat, double toLng,
                                       GeoDtos.RouteProfile profile) {
        if (!enabled) return estimate(fromLat, fromLng, toLat, toLng, profile);
        String key = cacheKey(fromLat, fromLng, toLat, toLng, profile);
        String cached = redis.opsForValue().get(key);
        if (cached != null) {
            try {
                JsonNode node = mapper.readTree(cached);
                return new GeoDtos.RouteResponse(
                        node.path("distanceMeters").asDouble(),
                        node.path("durationSeconds").asLong(), profile, true,
                        node.path("estimated").asBoolean(false));
            } catch (Exception ignored) {
                // A corrupt cache entry is less important than a fresh route.
            }
        }
        try {
            // Each OSRM instance has a dedicated Lua profile. The profile name
            // in the HTTP path is only a label; selecting the correct backend
            // is what keeps walking duration distinct from driving duration.
            String osrmProfile = profile == GeoDtos.RouteProfile.FOOT ? "foot" : "driving";
            String coordinates = fromLng + "," + fromLat + ";" + toLng + "," + toLat;
            String body = (profile == GeoDtos.RouteProfile.FOOT ? footHttp : carHttp).get()
                    .uri(uri -> uri.path("/route/v1/{profile}/{coordinates}")
                    .queryParam("overview", "false")
                    .queryParam("steps", "false")
                    .build(osrmProfile, coordinates)).retrieve().body(String.class);
            JsonNode route = mapper.readTree(body).path("routes").path(0);
            if (route.isMissingNode()) return estimate(fromLat, fromLng, toLat, toLng, profile);
            double distance = route.path("distance").asDouble(-1);
            long duration = Math.round(route.path("duration").asDouble(-1));
            if (distance < 0 || duration < 0) return estimate(fromLat, fromLng, toLat, toLng, profile);
            redis.opsForValue().set(key,
                    "{\"distanceMeters\":" + distance + ",\"durationSeconds\":" + duration
                            + ",\"estimated\":false}", CACHE_TTL);
            return new GeoDtos.RouteResponse(distance, duration, profile, true, false);
        } catch (Exception e) {
            log.warn("Route lookup failed: {}", e.getMessage());
            return estimate(fromLat, fromLng, toLat, toLng, profile);
        }
    }

    private static GeoDtos.RouteResponse estimate(double fromLat, double fromLng, double toLat, double toLng,
                                                  GeoDtos.RouteProfile profile) {
        double straightLineMeters = haversineMeters(fromLat, fromLng, toLat, toLng);
        // A city route is longer than the direct line. Conservative factors avoid
        // optimistic ETA promises while the real provider is disabled.
        double networkFactor = profile == GeoDtos.RouteProfile.FOOT ? 1.22 : 1.35;
        double speedMetersPerSecond = profile == GeoDtos.RouteProfile.FOOT
                ? 4.8 * 1000 / 3600
                : 25.0 * 1000 / 3600;
        long seconds = Math.max(60, Math.round(straightLineMeters * networkFactor / speedMetersPerSecond));
        return new GeoDtos.RouteResponse(straightLineMeters, seconds, profile, true, true);
    }

    private static double haversineMeters(double fromLat, double fromLng, double toLat, double toLng) {
        double earthRadiusMeters = 6_371_000;
        double latDelta = Math.toRadians(toLat - fromLat);
        double lngDelta = Math.toRadians(toLng - fromLng);
        double a = Math.sin(latDelta / 2) * Math.sin(latDelta / 2)
                + Math.cos(Math.toRadians(fromLat)) * Math.cos(Math.toRadians(toLat))
                * Math.sin(lngDelta / 2) * Math.sin(lngDelta / 2);
        return earthRadiusMeters * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private static RestClient client(String baseUrl) {
        return RestClient.builder().baseUrl(baseUrl.replaceAll("/+$", "")).build();
    }

    private static String cacheKey(double fromLat, double fromLng, double toLat, double toLng,
                                   GeoDtos.RouteProfile profile) {
        return CACHE_PREFIX + profile.name().toLowerCase(Locale.ROOT) + ":"
                + Math.round(fromLat * 10_000) + ":" + Math.round(fromLng * 10_000) + ":"
                + Math.round(toLat * 10_000) + ":" + Math.round(toLng * 10_000);
    }
}
