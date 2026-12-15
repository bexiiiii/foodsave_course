--liquibase formatted sql

--changeset foodsave:box-platform-settings
-- Настройки платформы, которые админ меняет без релиза. Первая — окно выдачи
-- по умолчанию: раньше это была константа 240 минут в коде.
CREATE TABLE IF NOT EXISTS boxes.platform_settings (
    setting_key     VARCHAR(64) PRIMARY KEY,
    setting_value   VARCHAR(255) NOT NULL,
    updated_by      UUID,
    updated_by_name VARCHAR(255),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO boxes.platform_settings (setting_key, setting_value)
VALUES ('box.default_pickup_duration_minutes', '240')
ON CONFLICT (setting_key) DO NOTHING;
