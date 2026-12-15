--liquibase formatted sql

--changeset foodsave:v1.2.0-payment-method
-- Способ оплаты транзакции. CARD — обычная карта (3DS redirect),
-- SAVED_CARD — оплата сохранённым токеном, GOOGLE_PAY / APPLE_PAY —
-- wallet-токен с устройства, пробрасывается в Paylink как есть.
ALTER TABLE payments.payments
    ADD COLUMN payment_method VARCHAR(16) NOT NULL DEFAULT 'CARD';

CREATE INDEX ix_payments_method ON payments.payments (payment_method);
