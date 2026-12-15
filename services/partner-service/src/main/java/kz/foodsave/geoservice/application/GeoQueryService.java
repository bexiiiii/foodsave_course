package kz.foodsave.geoservice.application;

import kz.foodsave.geoservice.api.dto.GeoDtos;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class GeoQueryService {

    private static final String NEARBY_SQL = """
            SELECT partner_id,
                   latitude,
                   longitude,
                   ST_Distance(
                       geo_point,
                       ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography
                   ) AS distance_m
            FROM geo.partner_locations
            WHERE is_active = TRUE
              AND (CAST(:cityId AS uuid) IS NULL OR city_id = CAST(:cityId AS uuid))
              AND ST_DWithin(
                       geo_point,
                       ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography,
                       :radius
                  )
            ORDER BY distance_m ASC
            LIMIT 50
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public GeoQueryService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<GeoDtos.NearbyPartner> findNearby(double lat, double lng, int radiusMeters, UUID cityId) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("lat", lat)
                .addValue("lng", lng)
                .addValue("radius", radiusMeters)
                .addValue("cityId", cityId == null ? null : cityId.toString());
        return jdbc.query(NEARBY_SQL, p, (rs, n) -> new GeoDtos.NearbyPartner(
                (UUID) rs.getObject("partner_id"),
                rs.getDouble("latitude"),
                rs.getDouble("longitude"),
                rs.getDouble("distance_m")
        ));
    }

    public record ZoneSubscriber(UUID userId, UUID subscriptionId, double distanceMeters) {}

    /**
     * Подписчики «Уведомить меня», в чью зону попадает заведение. На каждого
     * пользователя одна строка — ближайшая из его зон, чтобы человек с двумя
     * зонами рядом не получил два одинаковых пуша.
     */
    public List<ZoneSubscriber> zoneSubscribers(UUID partnerId) {
        // Координаты — из карточки заведения (partners.partners, та же база после
        // объединения сервисов). geo.partner_locations никто не заполняет: на проде
        // она пустая, и подборка в пик не находила ни одного подписчика зоны.
        return jdbc.query("""
                SELECT DISTINCT ON (s.user_id)
                       s.user_id, s.id, ST_Distance(s.geo_point, l.geo_point) AS distance_m
                FROM geo.notify_subscriptions s
                JOIN (SELECT ST_SetSRID(ST_MakePoint(p.longitude::float8, p.latitude::float8), 4326)::geography AS geo_point
                      FROM partners.partners p
                      WHERE p.id = :partnerId AND p.status = 'ACTIVE'
                        AND p.latitude IS NOT NULL AND p.longitude IS NOT NULL) l ON TRUE
                WHERE s.active = TRUE
                  AND ST_DWithin(s.geo_point, l.geo_point, s.radius_m)
                ORDER BY s.user_id, distance_m
                """,
                new MapSqlParameterSource("partnerId", partnerId),
                (rs, n) -> new ZoneSubscriber(
                        (UUID) rs.getObject("user_id"),
                        (UUID) rs.getObject("id"),
                        rs.getDouble("distance_m")));
    }

    public boolean isInsideRadius(double lat, double lng, double centerLat, double centerLng, int radiusMeters) {
        Double d = jdbc.queryForObject(
                """
                SELECT ST_Distance(
                    ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography,
                    ST_SetSRID(ST_MakePoint(:cLng, :cLat), 4326)::geography
                )
                """,
                new MapSqlParameterSource()
                        .addValue("lat", lat).addValue("lng", lng)
                        .addValue("cLat", centerLat).addValue("cLng", centerLng),
                Double.class);
        return d != null && d <= radiusMeters;
    }
}
