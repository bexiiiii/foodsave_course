--liquibase formatted sql

--changeset foodsave:box-schedule
ALTER TABLE boxes.boxes
    ADD COLUMN available_days   VARCHAR(32),                  -- CSV: MON,TUE,WED,...
    ADD COLUMN pickup_from      TIME,                         -- ежедневное окно начала
    ADD COLUMN pickup_to        TIME;                         -- ежедневное окно конца

--changeset foodsave:box-blackout-periods
CREATE TABLE boxes.box_blackouts (
    id              UUID PRIMARY KEY,
    box_id          UUID NOT NULL REFERENCES boxes.boxes(id) ON DELETE CASCADE,
    starts_at       TIMESTAMPTZ NOT NULL,
    ends_at         TIMESTAMPTZ NOT NULL,
    reason          VARCHAR(255),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_blackout_range CHECK (ends_at > starts_at)
);
CREATE INDEX ix_box_blackouts_box ON boxes.box_blackouts (box_id, starts_at);

--changeset foodsave:box-templates
CREATE TABLE boxes.box_templates (
    id              UUID PRIMARY KEY,
    partner_id      UUID NOT NULL,
    name            VARCHAR(255) NOT NULL,
    config          JSONB NOT NULL,                           -- snapshot title/items/pricing/etc.
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_template_partner_name UNIQUE (partner_id, name)
);
CREATE INDEX ix_box_templates_partner ON boxes.box_templates (partner_id);
