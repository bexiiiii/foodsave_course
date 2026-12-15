--liquibase formatted sql

--changeset foodsave:orders-cancellation-reason
-- Покупатель выбирает причину отмены в UI (передумал / не успевает забрать /
-- оформил случайно / другое) — раньше терялась совсем. Trust Score всё ещё
-- считается по таймингу (cancelByCustomer), не по причине — она только для
-- саппорта и партнёра, чтобы видеть, почему отменяют.
ALTER TABLE orders.orders
    ADD COLUMN IF NOT EXISTS cancellation_reason_code VARCHAR(24),
    ADD COLUMN IF NOT EXISTS cancellation_comment VARCHAR(500);
