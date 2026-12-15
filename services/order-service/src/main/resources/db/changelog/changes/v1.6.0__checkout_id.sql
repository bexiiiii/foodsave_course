--liquibase formatted sql

--changeset foodsave:order-checkout-id
ALTER TABLE orders.orders
    ADD COLUMN IF NOT EXISTS checkout_id VARCHAR(64);

CREATE INDEX IF NOT EXISTS ix_orders_checkout_id
    ON orders.orders (customer_id, checkout_id)
    WHERE checkout_id IS NOT NULL;
