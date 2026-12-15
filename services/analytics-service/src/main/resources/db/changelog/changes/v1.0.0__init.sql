--liquibase formatted sql

--changeset foodsave:analytics-init-schema
CREATE SCHEMA IF NOT EXISTS analytics;

-- ────────────────────────────────────────────────────────────────
-- Денормализованные таблицы метрик. Заполняются через RabbitMQ listeners.
-- Запросы admin/partner работают на read replica (см. application.yml).
-- ────────────────────────────────────────────────────────────────

--changeset foodsave:analytics-order-facts
CREATE TABLE analytics.order_facts (
    order_id            UUID PRIMARY KEY,
    partner_id          UUID NOT NULL,
    customer_id         UUID NOT NULL,
    box_id              UUID NOT NULL,
    quantity            INTEGER NOT NULL,
    total_amount        NUMERIC(12, 2) NOT NULL,
    partner_amount      NUMERIC(12, 2) NOT NULL,
    platform_amount     NUMERIC(12, 2) NOT NULL,
    status              VARCHAR(16) NOT NULL,
    food_weight_grams   BIGINT NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ NOT NULL,
    completed_at        TIMESTAMPTZ
);
CREATE INDEX ix_order_facts_partner_created ON analytics.order_facts (partner_id, created_at DESC);
CREATE INDEX ix_order_facts_status_created ON analytics.order_facts (status, created_at DESC);

--changeset foodsave:analytics-daily-rollup
CREATE TABLE analytics.partner_daily (
    partner_id          UUID NOT NULL,
    day                 DATE NOT NULL,
    total_orders        INTEGER NOT NULL DEFAULT 0,
    completed_orders    INTEGER NOT NULL DEFAULT 0,
    cancelled_orders    INTEGER NOT NULL DEFAULT 0,
    gmv_cents           BIGINT NOT NULL DEFAULT 0,
    partner_payout_cents BIGINT NOT NULL DEFAULT 0,
    saved_food_grams    BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (partner_id, day)
);

CREATE TABLE analytics.platform_daily (
    day                 DATE PRIMARY KEY,
    total_orders        INTEGER NOT NULL DEFAULT 0,
    completed_orders    INTEGER NOT NULL DEFAULT 0,
    gmv_cents           BIGINT NOT NULL DEFAULT 0,
    active_users        INTEGER NOT NULL DEFAULT 0,
    active_partners     INTEGER NOT NULL DEFAULT 0,
    saved_food_grams    BIGINT NOT NULL DEFAULT 0
);
