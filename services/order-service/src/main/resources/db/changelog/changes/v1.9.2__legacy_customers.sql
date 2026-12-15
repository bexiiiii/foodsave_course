--liquibase formatted sql

--changeset foodsave:legacy-customers
-- Покупатель мини-аппа старой платформы, чей заказ перенесён в новую (LegacyOrderReconciler).
-- В user-service такого человека нет, поэтому имя и телефон для карточки заказа лежат здесь.
--   customer_id — тот же служебный id, что стоит в orders.orders.customer_id
CREATE TABLE IF NOT EXISTS orders.legacy_customers (
    customer_id    UUID PRIMARY KEY,
    legacy_user_id BIGINT NOT NULL,
    name           VARCHAR(200),
    phone          VARCHAR(40),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
