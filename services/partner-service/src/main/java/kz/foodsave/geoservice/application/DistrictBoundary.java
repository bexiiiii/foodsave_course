package kz.foodsave.geoservice.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import kz.foodsave.shared.domain.exception.FoodSaveException;

/**
 * Граница района, которую админ вставляет из geojson.io / QGIS.
 *
 * <p>Аналитика дефицита считает попадание точек через {@code ST_GeomFromGeoJSON},
 * а PostGIS принимает только геометрию — не Feature и не FeatureCollection.
 * Поэтому здесь Feature разворачивается в его geometry, коллекция полигонов
 * склеивается в MultiPolygon, а кольца проверяются на замкнутость: иначе
 * один кривой район ронял бы весь запрос аналитики по городу.</p>
 */
public final class DistrictBoundary {

    private static final ObjectMapper JSON = new ObjectMapper();

    private DistrictBoundary() {}

    /**
     * @return нормализованная геометрия (Polygon / MultiPolygon) строкой или {@code null},
     *         если границу не передали (пустая строка тоже значит «без границы»)
     * @throws FoodSaveException BAD_REQUEST — не JSON, не полигон или кривые кольца
     */
    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) return null;
        JsonNode root;
        try {
            root = JSON.readTree(raw);
        } catch (Exception e) {
            throw bad("Граница района: это не JSON");
        }
        JsonNode geometry = geometryOf(root);
        validate(geometry);
        try {
            return JSON.writeValueAsString(geometry);
        } catch (Exception e) {
            throw bad("Граница района: не удалось сохранить GeoJSON");
        }
    }

    private static JsonNode geometryOf(JsonNode node) {
        if (node == null || !node.isObject()) throw bad("Граница района: ожидается объект GeoJSON");
        String type = node.path("type").asText("");
        switch (type) {
            case "Polygon", "MultiPolygon" -> {
                ObjectNode g = JSON.createObjectNode();
                g.put("type", type);
                g.set("coordinates", node.path("coordinates"));
                return g;
            }
            case "Feature" -> {
                return geometryOf(node.path("geometry"));
            }
            case "FeatureCollection" -> {
                JsonNode features = node.path("features");
                if (!features.isArray() || features.isEmpty()) {
                    throw bad("Граница района: в FeatureCollection нет объектов");
                }
                if (features.size() == 1) return geometryOf(features.get(0));
                ArrayNode polygons = JSON.createArrayNode();
                for (JsonNode f : features) {
                    JsonNode g = geometryOf(f);
                    if ("Polygon".equals(g.path("type").asText())) {
                        polygons.add(g.path("coordinates"));
                    } else {
                        g.path("coordinates").forEach(polygons::add);
                    }
                }
                ObjectNode multi = JSON.createObjectNode();
                multi.put("type", "MultiPolygon");
                multi.set("coordinates", polygons);
                return multi;
            }
            default -> throw bad("Граница района: нужен Polygon или MultiPolygon, получено «" + type + "»");
        }
    }

    private static void validate(JsonNode geometry) {
        JsonNode coords = geometry.path("coordinates");
        if ("Polygon".equals(geometry.path("type").asText())) {
            validatePolygon(coords);
        } else {
            if (!coords.isArray() || coords.isEmpty()) throw bad("Граница района: пустой MultiPolygon");
            for (JsonNode polygon : coords) validatePolygon(polygon);
        }
    }

    private static void validatePolygon(JsonNode rings) {
        if (!rings.isArray() || rings.isEmpty()) throw bad("Граница района: у полигона нет контура");
        for (JsonNode ring : rings) {
            if (!ring.isArray() || ring.size() < 4) {
                throw bad("Граница района: в контуре должно быть не меньше 4 точек");
            }
            for (JsonNode p : ring) {
                if (!p.isArray() || p.size() < 2 || !p.get(0).isNumber() || !p.get(1).isNumber()) {
                    throw bad("Граница района: точка должна быть [долгота, широта]");
                }
                double lng = p.get(0).asDouble();
                double lat = p.get(1).asDouble();
                if (lng < -180 || lng > 180 || lat < -90 || lat > 90) {
                    throw bad("Граница района: координаты вне диапазона — порядок [долгота, широта]");
                }
            }
            JsonNode first = ring.get(0);
            JsonNode last = ring.get(ring.size() - 1);
            if (first.get(0).asDouble() != last.get(0).asDouble() || first.get(1).asDouble() != last.get(1).asDouble()) {
                throw bad("Граница района: контур не замкнут — первая и последняя точки должны совпадать");
            }
        }
    }

    private static FoodSaveException bad(String message) {
        return new FoodSaveException("BAD_REQUEST", message);
    }
}
