package kz.foodsave.geoservice.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.geoservice.api.dto.GeoDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Service
public class GeocodingService {

    private static final Logger log = LoggerFactory.getLogger(GeocodingService.class);
    private static final Duration CACHE_TTL = Duration.ofHours(24);
    private static final String CACHE_PREFIX = "geo:geocode:";
    private static final long MIN_REQUEST_INTERVAL_MILLIS = 1_000;

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper = new ObjectMapper();
    private final RestClient http;
    private final Object requestLock = new Object();
    private long lastRequestAtMillis;

    public GeocodingService(StringRedisTemplate redis,
                            @Value("${foodsave.nominatim.base-url:https://nominatim.openstreetmap.org}") String baseUrl,
                            @Value("${foodsave.nominatim.user-agent:FoodSave/1.0 (support@foodsave.kz)}") String userAgent) {
        this.redis = redis;
        this.http = RestClient.builder()
                .baseUrl(baseUrl.replaceAll("/+$", ""))
                .defaultHeader(HttpHeaders.USER_AGENT, userAgent)
                .build();
    }

    public GeoDtos.GeocodeResponse geocode(String address) {
        if (address == null || address.isBlank()) {
            return new GeoDtos.GeocodeResponse(0, 0, false);
        }
        String key = CACHE_PREFIX + address.trim().toLowerCase();
        String cached = redis.opsForValue().get(key);
        if (cached != null) {
            try {
                JsonNode n = mapper.readTree(cached);
                return new GeoDtos.GeocodeResponse(n.get("lat").asDouble(), n.get("lng").asDouble(), n.get("found").asBoolean());
            } catch (Exception ignored) { /* fall through to refetch */ }
        }

        GeoDtos.GeocodeResponse resp = callNominatim(address);

        try {
            String json = "{\"lat\":%s,\"lng\":%s,\"found\":%s}"
                    .formatted(resp.latitude(), resp.longitude(), resp.found());
            redis.opsForValue().set(key, json, CACHE_TTL);
        } catch (Exception e) {
            log.debug("Redis cache write failed: {}", e.getMessage());
        }
        return resp;
    }

    private GeoDtos.GeocodeResponse callNominatim(String address) {
        synchronized (requestLock) {
            try {
                waitForRateLimit();
                lastRequestAtMillis = System.currentTimeMillis();
                String body = http.get()
                        .uri(uriBuilder -> uriBuilder
                                .path("/search")
                                .queryParam("q", address)
                                .queryParam("format", "jsonv2")
                                .queryParam("limit", 1)
                                .queryParam("countrycodes", "kz")
                                .build())
                        .retrieve()
                        .body(String.class);
                if (body == null) return notFound();

                JsonNode results = mapper.readTree(body);
                if (!results.isArray() || results.isEmpty()) return notFound();

                JsonNode first = results.get(0);
                return new GeoDtos.GeocodeResponse(
                        first.path("lat").asDouble(),
                        first.path("lon").asDouble(),
                        true
                );
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Nominatim geocoding interrupted");
                return notFound();
            } catch (Exception e) {
                log.warn("Nominatim geocoding failed: {}", e.getMessage());
                return notFound();
            }
        }
    }

    /**
     * Подсказки адресов по набранному тексту.
     *
     * <p>Точечный geocode отвечает одной координатой и не даёт человеку выбрать:
     * «Абая 10» есть в каждом городе. Здесь возвращаем несколько вариантов с
     * читаемым названием, чтобы заведение ткнуло в свой.</p>
     */
    public java.util.List<GeoDtos.AddressSuggestion> suggest(String query, int limit) {
        if (query == null || query.trim().length() < 3) return java.util.List.of();
        String text = query.trim();
        int size = Math.min(Math.max(limit, 1), 10);
        String key = CACHE_PREFIX + "sug:" + size + ":" + text.toLowerCase();
        String cached = redis.opsForValue().get(key);
        if (cached != null) {
            try {
                return parseSuggestions(mapper.readTree(cached));
            } catch (Exception ignored) { /* перезапросим */ }
        }

        String body;
        synchronized (requestLock) {
            try {
                waitForRateLimit();
                lastRequestAtMillis = System.currentTimeMillis();
                body = http.get()
                        .uri(uriBuilder -> uriBuilder
                                .path("/search")
                                .queryParam("q", text)
                                .queryParam("format", "jsonv2")
                                .queryParam("addressdetails", 1)
                                .queryParam("limit", size)
                                .queryParam("countrycodes", "kz")
                                .queryParam("accept-language", "ru")
                                .build())
                        .retrieve()
                        .body(String.class);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return java.util.List.of();
            } catch (Exception e) {
                log.warn("Nominatim suggest failed: {}", e.getMessage());
                return java.util.List.of();
            }
        }
        if (body == null) return java.util.List.of();
        try {
            JsonNode results = mapper.readTree(body);
            redis.opsForValue().set(key, body, CACHE_TTL);
            return parseSuggestions(results);
        } catch (Exception e) {
            log.warn("Nominatim suggest parse failed: {}", e.getMessage());
            return java.util.List.of();
        }
    }

    private static java.util.List<GeoDtos.AddressSuggestion> parseSuggestions(JsonNode results) {
        if (results == null || !results.isArray()) return java.util.List.of();
        java.util.List<GeoDtos.AddressSuggestion> out = new java.util.ArrayList<>();
        for (JsonNode n : results) {
            JsonNode a = n.path("address");
            String street = firstText(a, "road", "pedestrian", "street", "neighbourhood", "suburb");
            String house = firstText(a, "house_number");
            String city = firstText(a, "city", "town", "village");
            StringBuilder title = new StringBuilder();
            if (street != null) title.append(street);
            if (house != null) title.append(title.isEmpty() ? "" : " ").append(house);
            if (title.isEmpty()) {
                String name = n.path("name").asText("");
                title.append(name.isBlank() ? n.path("display_name").asText("") : name);
            }
            out.add(new GeoDtos.AddressSuggestion(
                    title.toString(),
                    n.path("display_name").asText(""),
                    city,
                    n.path("lat").asDouble(),
                    n.path("lon").asDouble()));
        }
        return out;
    }

    /**
     * Адрес по координатам — «ул. Панфилова 98», а не «43.2410, 76.9450».
     * Кэшируем по точке, округлённой до ~10 м: соседние нажатия на карту
     * не должны каждый раз ходить в Nominatim.
     */
    public String reverse(double lat, double lng) {
        String key = CACHE_PREFIX + "rev:" + Math.round(lat * 10_000) + ":" + Math.round(lng * 10_000);
        String cached = redis.opsForValue().get(key);
        if (cached != null) return cached.isEmpty() ? null : cached;
        String address = null;
        synchronized (requestLock) {
            try {
                waitForRateLimit();
                lastRequestAtMillis = System.currentTimeMillis();
                String body = http.get()
                        .uri(uriBuilder -> uriBuilder
                                .path("/reverse")
                                .queryParam("lat", lat)
                                .queryParam("lon", lng)
                                .queryParam("format", "jsonv2")
                                .queryParam("zoom", 18)
                                .queryParam("accept-language", "ru")
                                .build())
                        .retrieve()
                        .body(String.class);
                if (body != null) {
                    JsonNode a = mapper.readTree(body).path("address");
                    String street = firstText(a, "road", "pedestrian", "street", "neighbourhood", "suburb");
                    String house = firstText(a, "house_number");
                    String city = firstText(a, "city", "town", "village");
                    StringBuilder sb = new StringBuilder();
                    if (street != null) sb.append(street);
                    if (house != null) sb.append(sb.isEmpty() ? "" : " ").append(house);
                    if (city != null) sb.append(sb.isEmpty() ? "" : ", ").append(city);
                    address = sb.isEmpty() ? null : sb.toString();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.warn("Nominatim reverse geocoding failed: {}", e.getMessage());
                return null; // не кэшируем сбой
            }
        }
        try {
            redis.opsForValue().set(key, address == null ? "" : address, CACHE_TTL);
        } catch (Exception e) {
            log.debug("Redis cache write failed: {}", e.getMessage());
        }
        return address;
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String f : fields) {
            String v = node.path(f).asText("");
            if (!v.isBlank()) return v;
        }
        return null;
    }

    private void waitForRateLimit() throws InterruptedException {
        long waitMillis = MIN_REQUEST_INTERVAL_MILLIS
                - (System.currentTimeMillis() - lastRequestAtMillis);
        if (waitMillis > 0) Thread.sleep(waitMillis);
    }

    private GeoDtos.GeocodeResponse notFound() {
        return new GeoDtos.GeocodeResponse(0, 0, false);
    }
}
