--liquibase formatted sql

--changeset foodsave:analytics-order-fact-checkout-id
ALTER TABLE analytics.order_facts
    ADD COLUMN IF NOT EXISTS checkout_id VARCHAR(64);

CREATE INDEX IF NOT EXISTS ix_order_facts_checkout
    ON analytics.order_facts (checkout_id, created_at)
    WHERE checkout_id IS NOT NULL;
