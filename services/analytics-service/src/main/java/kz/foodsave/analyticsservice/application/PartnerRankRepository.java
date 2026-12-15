package kz.foodsave.analyticsservice.application;

import kz.foodsave.analyticsservice.domain.TopPartner;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.List;

@Repository
public class PartnerRankRepository {

    private static final String TOP_BY_GMV = """
            SELECT partner_id, total_orders, completed_orders,
                   gmv, partner_payout, avg_order_value, saved_food_grams, last_order_at
            FROM analytics.partner_rank_30d
            ORDER BY gmv DESC
            LIMIT :limit
            """;

    private static final String TOP_BY_ORDERS = """
            SELECT partner_id, total_orders, completed_orders,
                   gmv, partner_payout, avg_order_value, saved_food_grams, last_order_at
            FROM analytics.partner_rank_30d
            ORDER BY total_orders DESC
            LIMIT :limit
            """;

    private static final String REFRESH_MV = "REFRESH MATERIALIZED VIEW CONCURRENTLY analytics.partner_rank_30d";

    private final NamedParameterJdbcTemplate jdbc;

    public PartnerRankRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<TopPartner> topByGmv(int limit) {
        return jdbc.query(TOP_BY_GMV,
                new MapSqlParameterSource("limit", limit),
                (rs, n) -> mapRow(rs));
    }

    public List<TopPartner> topByOrders(int limit) {
        return jdbc.query(TOP_BY_ORDERS,
                new MapSqlParameterSource("limit", limit),
                (rs, n) -> mapRow(rs));
    }

    /** REFRESH MV CONCURRENTLY (требует UNIQUE-индекса, мы его создали). */
    public void refresh() {
        jdbc.getJdbcTemplate().execute(REFRESH_MV);
    }

    private static TopPartner mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp last = rs.getTimestamp("last_order_at");
        return new TopPartner(
                (java.util.UUID) rs.getObject("partner_id"),
                rs.getLong("total_orders"),
                rs.getLong("completed_orders"),
                rs.getBigDecimal("gmv") == null ? BigDecimal.ZERO : rs.getBigDecimal("gmv"),
                rs.getBigDecimal("partner_payout") == null ? BigDecimal.ZERO : rs.getBigDecimal("partner_payout"),
                rs.getBigDecimal("avg_order_value") == null ? BigDecimal.ZERO : rs.getBigDecimal("avg_order_value"),
                rs.getLong("saved_food_grams"),
                last == null ? null : last.toInstant()
        );
    }
}
