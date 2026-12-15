package kz.foodsave.analyticsservice.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.analyticsservice.domain.ClientEvent;
import kz.foodsave.analyticsservice.domain.ClientEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class ClientEventService {

    private static final int MAX_PROPERTIES = 40;
    private static final int MAX_PROPERTY_VALUE_LENGTH = 256;
    /** Analytics never stores directly identifying customer data. */
    private static final Set<String> PRIVATE_PROPERTY_NAMES = Set.of(
            "email", "phone", "name", "first_name", "last_name",
            "telegram_id", "password", "token", "access_token", "refresh_token");

    private final ClientEventRepository repo;
    private final ObjectMapper objectMapper;

    public ClientEventService(ClientEventRepository repo, ObjectMapper objectMapper) {
        this.repo = repo;
        this.objectMapper = objectMapper;
    }

    public record Incoming(UUID eventId, String eventType, String objectType, UUID objectId,
                           String source, String utm, UUID cityId, String sessionId, Instant occurredAt,
                           String anonymousId, String platform, String appVersion, Short schemaVersion,
                           String sourceSurface, String campaignId, String checkoutId,
                           String notificationId, String experimentId, String experimentVariant,
                           java.util.Map<String, Object> properties) {}

    @Transactional
    public int ingest(UUID userId, List<Incoming> events) {
        List<ClientEvent> batch = new ArrayList<>(events.size());
        for (Incoming e : events) {
            if (e.eventType() == null || e.eventType().isBlank()) continue;
            UUID eventId = e.eventId() == null ? UUID.randomUUID() : e.eventId();
            // A retry carries the same id. Drop it before JPA reaches the DB
            // so a timeout cannot turn into a permanently failing batch.
            if (repo.existsById(eventId)) continue;
            batch.add(new ClientEvent(eventId, userId, e.sessionId(), trim(e.anonymousId(), 64),
                    trim(e.platform(), 16), trim(e.appVersion(), 32), e.schemaVersion(),
                    trim(e.sourceSurface(), 64), trim(e.campaignId(), 96), trim(e.checkoutId(), 64),
                    trim(e.notificationId(), 64), trim(e.experimentId(), 96), trim(e.experimentVariant(), 32),
                    propertiesJson(e.properties()), canonicalEventType(e.eventType()), trim(e.objectType(), 32),
                    e.objectId(), trim(e.source(), 48), trim(e.utm(), 255), e.cityId(), e.occurredAt()));
        }
        repo.saveAll(batch);
        return batch.size();
    }

    private String propertiesJson(java.util.Map<String, Object> properties) {
        Map<String, Object> safe = sanitizeProperties(properties);
        if (safe.isEmpty()) return null;
        try {
            return objectMapper.writeValueAsString(safe);
        } catch (JsonProcessingException ignored) {
            return null;
        }
    }

    static Map<String, Object> sanitizeProperties(Map<String, Object> properties) {
        if (properties == null || properties.isEmpty()) return Map.of();
        Map<String, Object> safe = new LinkedHashMap<>();
        for (var entry : properties.entrySet()) {
            if (safe.size() >= MAX_PROPERTIES) break;
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            if (key.isEmpty() || isPrivateProperty(key)) continue;
            Object value = safeValue(entry.getValue());
            if (value != null) safe.put(key, value);
        }
        return safe;
    }

    private static boolean isPrivateProperty(String key) {
        String normalized = key.toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        return PRIVATE_PROPERTY_NAMES.contains(normalized);
    }

    private static Object safeValue(Object value) {
        if (value instanceof String text) return trim(text, MAX_PROPERTY_VALUE_LENGTH);
        if (value instanceof Number || value instanceof Boolean) return value;
        return null;
    }

    private static String trim(String value, int max) {
        if (value == null || value.isBlank()) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** The mobile client uses readable snake_case, BI stores one stable vocabulary. */
    static String canonicalEventType(String value) {
        return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "app_open" -> "APP_OPEN";
            case "box_view", "view_box" -> "VIEW_BOX";
            case "open_box" -> "OPEN_BOX";
            case "add_cart", "cart_added" -> "ADD_CART";
            case "checkout_started", "checkout" -> "CHECKOUT";
            case "purchase_success", "purchase" -> "PURCHASE";
            case "purchase_failed" -> "PURCHASE_FAILED";
            case "booking_created" -> "BOOKING_CREATED";
            case "order_fulfilled", "order_completed" -> "ORDER_FULFILLED";
            case "push_opened" -> "PUSH_OPENED";
            default -> value.trim().toUpperCase(java.util.Locale.ROOT);
        };
    }
}
