--liquibase formatted sql

--changeset foodsave:commission-init-schema
CREATE SCHEMA IF NOT EXISTS commissions;

--changeset foodsave:commission-init-tables
CREATE TABLE commissions.global_commission (
    id              SMALLINT PRIMARY KEY DEFAULT 1,
    rate_percent    NUMERIC(5, 2) NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by      UUID,
    CONSTRAINT only_one_row CHECK (id = 1)
);

INSERT INTO commissions.global_commission (id, rate_percent) VALUES (1, 15.00);

CREATE TABLE commissions.partner_overrides (
    partner_id      UUID PRIMARY KEY,
    rate_percent    NUMERIC(5, 2) NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by      UUID
);

CREATE TABLE commissions.commission_history (
    id              UUID PRIMARY KEY,
    scope           VARCHAR(16) NOT NULL,             -- GLOBAL | PARTNER
    partner_id      UUID,                             -- NULL для GLOBAL
    old_rate        NUMERIC(5, 2),
    new_rate        NUMERIC(5, 2) NOT NULL,
    changed_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    changed_by      UUID
);
CREATE INDEX ix_commission_history_partner ON commissions.commission_history (partner_id, changed_at DESC);
