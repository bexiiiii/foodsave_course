--liquibase formatted sql

--changeset foodsave:advertising-init-schema
CREATE SCHEMA IF NOT EXISTS advertising;

--changeset foodsave:advertising-campaigns
CREATE TABLE advertising.campaigns (
    id                       UUID PRIMARY KEY,
    name                     VARCHAR(255) NOT NULL,
    type                     VARCHAR(32) NOT NULL,
    placement                VARCHAR(64),
    locale                   VARCHAR(5),
    city_id                  UUID,
    title                    VARCHAR(255),
    body                     TEXT,
    image_url                VARCHAR(500),
    deep_link                VARCHAR(500),
    weight                   INTEGER NOT NULL DEFAULT 100,
    geo_lat                  NUMERIC(10, 8),
    geo_lng                  NUMERIC(11, 8),
    geo_radius_meters        INTEGER,
    frequency_cap_per_week   INTEGER NOT NULL DEFAULT 3,
    budget_total_cents       BIGINT,
    spend_cents              BIGINT NOT NULL DEFAULT 0,
    cost_per_impression_cents INTEGER NOT NULL DEFAULT 0,
    starts_at                TIMESTAMPTZ NOT NULL,
    ends_at                  TIMESTAMPTZ NOT NULL,
    status                   VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by               UUID
);
CREATE INDEX ix_campaigns_active ON advertising.campaigns (status, starts_at, ends_at)
    WHERE status IN ('SCHEDULED', 'ACTIVE');
CREATE INDEX ix_campaigns_type_placement ON advertising.campaigns (type, placement, locale, city_id)
    WHERE status = 'ACTIVE';

--changeset foodsave:advertising-impressions
CREATE TABLE advertising.impressions (
    id              UUID PRIMARY KEY,
    campaign_id     UUID NOT NULL REFERENCES advertising.campaigns(id) ON DELETE CASCADE,
    user_id         UUID,
    placement       VARCHAR(64),
    impressed_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_impressions_campaign_time ON advertising.impressions (campaign_id, impressed_at DESC);
CREATE INDEX ix_impressions_user_time ON advertising.impressions (user_id, impressed_at DESC);
