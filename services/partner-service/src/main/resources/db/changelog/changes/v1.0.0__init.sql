--liquibase formatted sql

--changeset foodsave:partner-init-schema
CREATE SCHEMA IF NOT EXISTS partners;
SET search_path TO partners;

CREATE TABLE partners.cities (
    id        UUID PRIMARY KEY,
    name      VARCHAR(255) NOT NULL,
    name_kz   VARCHAR(255),
    name_en   VARCHAR(255),
    timezone  VARCHAR(64) DEFAULT 'Asia/Almaty',
    is_active BOOLEAN NOT NULL DEFAULT TRUE
);

INSERT INTO partners.cities (id, name, name_kz, name_en) VALUES
  ('11111111-1111-1111-1111-111111111111', 'Алматы', 'Алматы', 'Almaty'),
  ('22222222-2222-2222-2222-222222222222', 'Астана', 'Астана', 'Astana'),
  ('33333333-3333-3333-3333-333333333333', 'Шымкент', 'Шымкент', 'Shymkent');

CREATE TABLE partners.categories (
    id        UUID PRIMARY KEY,
    name      VARCHAR(255) NOT NULL,
    slug      VARCHAR(100) NOT NULL UNIQUE
);

INSERT INTO partners.categories (id, name, slug) VALUES
  ('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa', 'Кафе',     'cafe'),
  ('bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb', 'Ресторан', 'restaurant'),
  ('cccccccc-cccc-cccc-cccc-cccccccccccc', 'Пекарня',  'bakery'),
  ('dddddddd-dddd-dddd-dddd-dddddddddddd', 'Супермаркет', 'supermarket');

CREATE TABLE partners.partners (
    id                       UUID PRIMARY KEY,
    keycloak_user_id         UUID NOT NULL UNIQUE,
    foodsave_id              VARCHAR(20) NOT NULL UNIQUE,
    name                     VARCHAR(255) NOT NULL,
    slug                     VARCHAR(255) NOT NULL UNIQUE,
    city_id                  UUID NOT NULL REFERENCES partners.cities(id),
    category_id              UUID REFERENCES partners.categories(id),
    status                   VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    commission_rate_override DECIMAL(5,2),
    address                  VARCHAR(500),
    latitude                 DECIMAL(10,8),
    longitude                DECIMAL(11,8),
    geo_point                public.GEOGRAPHY(POINT, 4326),
    pos_type                 VARCHAR(50),
    pos_credentials          JSONB,
    locale                   VARCHAR(5) NOT NULL DEFAULT 'ru',
    is_active                BOOLEAN NOT NULL DEFAULT FALSE,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at               TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_partners_city   ON partners.partners(city_id);
CREATE INDEX idx_partners_status ON partners.partners(status);
CREATE INDEX idx_partners_geo    ON partners.partners USING GIST(geo_point);

CREATE TABLE partners.partner_translations (
    id          UUID PRIMARY KEY,
    partner_id  UUID NOT NULL REFERENCES partners.partners(id) ON DELETE CASCADE,
    locale      VARCHAR(5) NOT NULL,
    name        VARCHAR(255) NOT NULL,
    description TEXT,
    UNIQUE(partner_id, locale)
);

--rollback DROP SCHEMA partners CASCADE;
