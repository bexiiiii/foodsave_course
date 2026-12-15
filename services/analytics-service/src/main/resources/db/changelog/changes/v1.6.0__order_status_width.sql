--liquibase formatted sql

--changeset foodsave:analytics-order-status-width
-- PARTNER_CANCELLED — 17 символов и не помещался в VARCHAR(16): смена статуса падала,
-- отменённые заведением заказы навсегда оставались PENDING в аналитике.
-- Тип колонки нельзя менять, пока на неё смотрит materialized view, — пересоздаём её
-- с прежним определением (v1.1.0).
DROP MATERIALIZED VIEW IF EXISTS analytics.partner_rank_30d;

ALTER TABLE analytics.order_facts ALTER COLUMN status TYPE VARCHAR(32);

CREATE MATERIALIZED VIEW analytics.partner_rank_30d AS
SELECT
    o.partner_id,
    COUNT(*)                                              AS total_orders,
    COUNT(*) FILTER (WHERE o.status = 'COMPLETED')        AS completed_orders,
    COALESCE(SUM(o.total_amount)         FILTER (WHERE o.status IN ('CONFIRMED','READY','COMPLETED')), 0) AS gmv,
    COALESCE(SUM(o.partner_amount)       FILTER (WHERE o.status = 'COMPLETED'), 0) AS partner_payout,
    COALESCE(AVG(o.total_amount)         FILTER (WHERE o.status IN ('CONFIRMED','READY','COMPLETED')), 0) AS avg_order_value,
    COALESCE(SUM(o.food_weight_grams)    FILTER (WHERE o.status = 'COMPLETED'), 0) AS saved_food_grams,
    MAX(o.created_at)                                     AS last_order_at
FROM analytics.order_facts o
WHERE o.created_at >= now() - INTERVAL '30 days'
GROUP BY o.partner_id;

CREATE UNIQUE INDEX uq_partner_rank_30d ON analytics.partner_rank_30d (partner_id);
CREATE INDEX ix_partner_rank_30d_gmv ON analytics.partner_rank_30d (gmv DESC);
CREATE INDEX ix_partner_rank_30d_orders ON analytics.partner_rank_30d (total_orders DESC);
