--liquibase formatted sql

--changeset foodsave:legacy-box-links
-- Бокс, созданный на новой платформе и выгруженный в старый бэкенд (mini-app) как товар.
-- После выгрузки остатком такого бокса владеет старая БД — как у боксов, пришедших оттуда:
-- заказ из нового приложения резервирует товар там (LegacyBridge), а синхронизация
-- (scripts/legacy-sync) подтягивает остаток обратно. Строки пишет скрипт синхронизации.
--   pushed_hash — отпечаток полей бокса, уже отправленных в старую БД (цена, название, окно…)
CREATE TABLE IF NOT EXISTS orders.legacy_box_links (
    box_id      UUID PRIMARY KEY,
    product_id  BIGINT NOT NULL UNIQUE,
    pushed_hash VARCHAR(64),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
