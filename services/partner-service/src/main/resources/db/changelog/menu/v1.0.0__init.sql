--liquibase formatted sql

--changeset foodsave:menu-init-schema
CREATE SCHEMA IF NOT EXISTS menu;

--changeset foodsave:menu-init-tables
CREATE TABLE menu.menu_items (
    id              UUID PRIMARY KEY,
    partner_id      UUID NOT NULL,
    external_id     VARCHAR(128),
    name            VARCHAR(255) NOT NULL,
    description     TEXT,
    category        VARCHAR(128),
    price           NUMERIC(12, 2) NOT NULL DEFAULT 0,
    stock_quantity  INTEGER NOT NULL DEFAULT 0,
    image_url       VARCHAR(500),
    is_archived     BOOLEAN NOT NULL DEFAULT FALSE,
    source          VARCHAR(32) NOT NULL DEFAULT 'MANUAL',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_menu_partner_external UNIQUE (partner_id, external_id)
);

CREATE INDEX ix_menu_items_partner ON menu.menu_items (partner_id) WHERE is_archived = FALSE;
CREATE INDEX ix_menu_items_low_stock ON menu.menu_items (partner_id, stock_quantity) WHERE is_archived = FALSE;

CREATE TABLE menu.pos_sync_log (
    id            UUID PRIMARY KEY,
    partner_id    UUID NOT NULL,
    started_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at   TIMESTAMPTZ,
    status        VARCHAR(32) NOT NULL,
    items_added   INTEGER NOT NULL DEFAULT 0,
    items_updated INTEGER NOT NULL DEFAULT 0,
    error_msg     TEXT
);
