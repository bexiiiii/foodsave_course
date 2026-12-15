--liquibase formatted sql

--changeset foodsave:geo-init-extension
CREATE EXTENSION IF NOT EXISTS postgis;

--changeset foodsave:geo-init-schema
CREATE SCHEMA IF NOT EXISTS geo;

--changeset foodsave:geo-init-tables
CREATE TABLE geo.partner_locations (
    partner_id  UUID PRIMARY KEY,
    city_id     UUID NOT NULL,
    latitude    NUMERIC(10, 8) NOT NULL,
    longitude   NUMERIC(11, 8) NOT NULL,
    geo_point   GEOGRAPHY(Point, 4326) GENERATED ALWAYS AS (
                    ST_SetSRID(ST_MakePoint(longitude::double precision, latitude::double precision), 4326)::geography
                ) STORED,
    is_active   BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_partner_locations_geo ON geo.partner_locations USING GIST (geo_point);
CREATE INDEX ix_partner_locations_city ON geo.partner_locations (city_id) WHERE is_active = TRUE;
