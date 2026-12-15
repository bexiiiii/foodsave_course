--liquibase formatted sql

--changeset foodsave:analytics-listings
-- Когда партнёр выкладывает бокс. Используется для heatmap часов/дней
-- "когда партнёры публикуют" + аналитики времени выкладывания.
CREATE TABLE analytics.box_listings (
    box_id              UUID PRIMARY KEY,
    partner_id          UUID NOT NULL,
    price               NUMERIC(12, 2) NOT NULL,
    quantity            INTEGER NOT NULL,
    pickup_window_start TIMESTAMPTZ NOT NULL,
    pickup_window_end   TIMESTAMPTZ NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL,
    -- Денормализованные поля для быстрых group-by без EXTRACT()
    created_dow         SMALLINT NOT NULL,             -- 1=ISO Mon ... 7=Sun
    created_hour        SMALLINT NOT NULL              -- 0..23
);
CREATE INDEX ix_box_listings_partner_time ON analytics.box_listings (partner_id, created_at DESC);
CREATE INDEX ix_box_listings_dow_hour ON analytics.box_listings (created_dow, created_hour);

--changeset foodsave:analytics-order-facts-denorm
-- Денормализованные поля для heatmap'ов по заказам без EXTRACT() в hot path
ALTER TABLE analytics.order_facts
    ADD COLUMN created_dow  SMALLINT,
    ADD COLUMN created_hour SMALLINT;

UPDATE analytics.order_facts
SET created_dow  = EXTRACT(ISODOW FROM created_at)::smallint,
    created_hour = EXTRACT(HOUR   FROM created_at)::smallint
WHERE created_dow IS NULL;

ALTER TABLE analytics.order_facts
    ALTER COLUMN created_dow  SET NOT NULL,
    ALTER COLUMN created_hour SET NOT NULL;

CREATE INDEX ix_order_facts_dow_hour ON analytics.order_facts (created_dow, created_hour);
CREATE INDEX ix_order_facts_box ON analytics.order_facts (box_id, status);

--changeset foodsave:analytics-partner-rank-mv
-- Materialized view для топ-партнёров за последние 30 дней.
-- Обновляется по cron (см. PartnerRankRefresher).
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
