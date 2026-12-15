--liquibase formatted sql

--changeset foodsave:legacy-bridge-links
-- Связь заказа нового приложения с заказом старого бэкенда (Telegram mini-app).
-- На проде таблицу когда-то создал python-скрипт синхронизации, поэтому IF NOT EXISTS.
-- Строки скрипта (managed = false) мост не трогает: их статусы уже разошлись и
-- переносить их задним числом нельзя.
CREATE TABLE IF NOT EXISTS orders.legacy_synced_orders (
    order_id        UUID PRIMARY KEY,
    legacy_order_id BIGINT NOT NULL,
    synced_at       TIMESTAMPTZ DEFAULT now()
);
ALTER TABLE orders.legacy_synced_orders ADD COLUMN IF NOT EXISTS managed            BOOLEAN     NOT NULL DEFAULT false;
ALTER TABLE orders.legacy_synced_orders ADD COLUMN IF NOT EXISTS settled            BOOLEAN     NOT NULL DEFAULT false;
ALTER TABLE orders.legacy_synced_orders ADD COLUMN IF NOT EXISTS pushed_status      VARCHAR(32);
ALTER TABLE orders.legacy_synced_orders ADD COLUMN IF NOT EXISTS legacy_status      VARCHAR(32);
ALTER TABLE orders.legacy_synced_orders ADD COLUMN IF NOT EXISTS pickup_code_pushed BOOLEAN     NOT NULL DEFAULT false;
ALTER TABLE orders.legacy_synced_orders ADD COLUMN IF NOT EXISTS attempts           INTEGER     NOT NULL DEFAULT 0;
ALTER TABLE orders.legacy_synced_orders ADD COLUMN IF NOT EXISTS last_error         VARCHAR(500);
ALTER TABLE orders.legacy_synced_orders ADD COLUMN IF NOT EXISTS updated_at         TIMESTAMPTZ NOT NULL DEFAULT now();
UPDATE orders.legacy_synced_orders SET settled = true WHERE managed = false;
CREATE UNIQUE INDEX IF NOT EXISTS ux_legacy_synced_orders_legacy ON orders.legacy_synced_orders (legacy_order_id);
CREATE INDEX IF NOT EXISTS ix_legacy_synced_orders_unsettled ON orders.legacy_synced_orders (synced_at) WHERE managed AND NOT settled;
