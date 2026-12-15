--liquibase formatted sql

--changeset foodsave:pos-init-schema
CREATE SCHEMA IF NOT EXISTS pos;

--changeset foodsave:pos-init-tables
CREATE TABLE pos.pos_credentials (
    partner_id     UUID PRIMARY KEY,
    adapter_name   VARCHAR(64) NOT NULL,
    credentials    TEXT NOT NULL,
    is_active      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE pos.sync_runs (
    id              UUID PRIMARY KEY,
    partner_id      UUID NOT NULL,
    adapter_name    VARCHAR(64) NOT NULL,
    started_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at     TIMESTAMPTZ,
    status          VARCHAR(32) NOT NULL,
    items_synced    INTEGER NOT NULL DEFAULT 0,
    items_failed    INTEGER NOT NULL DEFAULT 0,
    error_message   TEXT
);

CREATE INDEX ix_sync_runs_partner ON pos.sync_runs (partner_id, started_at DESC);
