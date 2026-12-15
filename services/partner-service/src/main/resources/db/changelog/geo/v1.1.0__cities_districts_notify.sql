--liquibase formatted sql

--changeset foodsave:geo-cities
CREATE TABLE geo.cities (
    id            UUID PRIMARY KEY,
    name_ru       VARCHAR(128) NOT NULL,
    name_kz       VARCHAR(128),
    name_en       VARCHAR(128),
    active        BOOLEAN NOT NULL DEFAULT TRUE,
    service_paused BOOLEAN NOT NULL DEFAULT FALSE,
    pause_reason  VARCHAR(255),
    resume_at     TIMESTAMPTZ,
    notify_radius_default_m INTEGER NOT NULL DEFAULT 2000,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

--changeset foodsave:geo-districts
CREATE TABLE geo.districts (
    id          UUID PRIMARY KEY,
    city_id     UUID NOT NULL REFERENCES geo.cities(id) ON DELETE CASCADE,
    name        VARCHAR(128) NOT NULL,
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    boundary_geojson TEXT,                  -- опционально: полигон границ (GeoJSON)
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_districts_city ON geo.districts (city_id);

--changeset foodsave:geo-notify-subscriptions
CREATE TABLE geo.notify_subscriptions (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL,
    city_id     UUID,
    latitude    NUMERIC(10, 8) NOT NULL,
    longitude   NUMERIC(11, 8) NOT NULL,
    geo_point   GEOGRAPHY(Point, 4326) GENERATED ALWAYS AS (
                    ST_SetSRID(ST_MakePoint(longitude::double precision, latitude::double precision), 4326)::geography
                ) STORED,
    radius_m    INTEGER NOT NULL DEFAULT 2000,
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_notify_sub_user ON geo.notify_subscriptions (user_id);
CREATE INDEX ix_notify_sub_geo ON geo.notify_subscriptions USING GIST (geo_point) WHERE active = TRUE;
