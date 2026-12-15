--liquibase formatted sql

--changeset foodsave:order-platform-settings
-- Настройки заказов, которые админ меняет без релиза. Первая — за сколько минут до начала
-- выдачи заведению приходит «Скоро выдача» (раньше — константа 2 часа в коде).
CREATE TABLE IF NOT EXISTS orders.platform_settings (
    setting_key     VARCHAR(64) PRIMARY KEY,
    setting_value   VARCHAR(255) NOT NULL,
    updated_by      UUID,
    updated_by_name VARCHAR(255),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
