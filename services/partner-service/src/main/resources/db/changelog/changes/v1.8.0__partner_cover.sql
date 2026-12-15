--liquibase formatted sql

--changeset foodsave:partner-cover-and-photos
-- Обложка заведения и галерея. Раньше в карточке была только маленькая
-- эмблема, а вместо обложки подставлялось фото случайного бокса.
ALTER TABLE partners.partners
    ADD COLUMN IF NOT EXISTS cover_url  VARCHAR(500),
    ADD COLUMN IF NOT EXISTS photo_urls JSONB NOT NULL DEFAULT '[]'::jsonb;
