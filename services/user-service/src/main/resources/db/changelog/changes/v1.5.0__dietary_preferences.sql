--liquibase formatted sql

--changeset foodsave:user-dietary-preferences
-- Пищевые предпочтения покупателя: по ним фильтруется выдача боксов
-- (boxes.dietary_tags) и подбираются пуши.
ALTER TABLE users.users
    ADD COLUMN IF NOT EXISTS dietary_preferences TEXT[] NOT NULL DEFAULT '{}',
    ADD COLUMN IF NOT EXISTS favorite_categories TEXT[] NOT NULL DEFAULT '{}',
    ADD COLUMN IF NOT EXISTS max_distance_meters INTEGER;

--changeset foodsave:user-last-location
-- Последнее местоположение: приложение сохраняет его, чтобы не спрашивать
-- геолокацию заново и показывать «рядом с вами» сразу после запуска.
ALTER TABLE users.users
    ADD COLUMN IF NOT EXISTS last_latitude  NUMERIC(10,8),
    ADD COLUMN IF NOT EXISTS last_longitude NUMERIC(11,8),
    ADD COLUMN IF NOT EXISTS last_address   VARCHAR(500),
    ADD COLUMN IF NOT EXISTS last_city_id   UUID,
    ADD COLUMN IF NOT EXISTS location_updated_at TIMESTAMPTZ;
