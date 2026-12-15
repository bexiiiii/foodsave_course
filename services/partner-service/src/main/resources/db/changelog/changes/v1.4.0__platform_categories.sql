--liquibase formatted sql

--changeset foodsave:platform-categories
-- Единое управление категориями (screens 78-81): 3 вида в одной таблице.
CREATE TABLE partners.platform_categories (
    id          UUID PRIMARY KEY,
    kind        VARCHAR(16) NOT NULL,        -- ESTABLISHMENT, DISH, CUISINE
    name_ru     VARCHAR(128) NOT NULL,
    name_kz     VARCHAR(128),
    name_en     VARCHAR(128),
    icon_url    VARCHAR(500),
    sort_order  INTEGER NOT NULL DEFAULT 0,
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    on_home     BOOLEAN NOT NULL DEFAULT FALSE,  -- только для ESTABLISHMENT (чипсы на Home)
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_platform_categories_kind ON partners.platform_categories (kind, sort_order);
