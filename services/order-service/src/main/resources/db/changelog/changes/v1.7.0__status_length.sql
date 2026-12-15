--liquibase formatted sql

--changeset foodsave:order-status-length
-- PARTNER_CANCELLED — 17 символов, а колонка была на 16: любая отмена
-- заказа заведением падала на вставке.
ALTER TABLE orders.orders ALTER COLUMN status TYPE VARCHAR(32);
ALTER TABLE orders.outbox ALTER COLUMN status TYPE VARCHAR(32);
