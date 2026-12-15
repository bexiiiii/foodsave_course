--liquibase formatted sql

--changeset foodsave:order-reviewed-flag
ALTER TABLE orders.orders
    ADD COLUMN IF NOT EXISTS reviewed BOOLEAN NOT NULL DEFAULT FALSE;
