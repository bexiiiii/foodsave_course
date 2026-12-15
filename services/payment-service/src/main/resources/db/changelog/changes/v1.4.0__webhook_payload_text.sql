--liquibase formatted sql

--changeset foodsave:webhook-payload-text
-- Тело webhook'а хранится как есть, а провайдеры шлют разные форматы:
-- Paylink — JSON, FreedomPay — application/x-www-form-urlencoded.
-- JSONB подходил только первому и ронял вставку для остальных.
ALTER TABLE payments.webhook_events
    ALTER COLUMN payload TYPE TEXT USING payload::text;
