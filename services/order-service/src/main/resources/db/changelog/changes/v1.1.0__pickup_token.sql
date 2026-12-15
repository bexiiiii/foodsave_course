--liquibase formatted sql

--changeset foodsave:order-pickup-token-version
-- QR-самовывоз: версия инвалидирует ранее выданные подписанные pickup-токены.
-- bump pickup_token_version → старые QR заказа становятся невалидны (anti-replay скрина).
ALTER TABLE orders.orders
    ADD COLUMN pickup_token_version INTEGER NOT NULL DEFAULT 1;
