--liquibase formatted sql

--changeset foodsave:box-templates
CREATE TABLE boxes.box_templates (
    id                  UUID PRIMARY KEY,
    partner_id          UUID NOT NULL,
    name                VARCHAR(255) NOT NULL,
    category            VARCHAR(64),
    description         TEXT,
    image_url           VARCHAR(500),
    pickup_rules        TEXT,
    default_price       NUMERIC(12,2),               -- цена бокса по умолчанию (для авто-создания)
    default_discount_percent NUMERIC(5,2),
    default_quantity    INTEGER NOT NULL DEFAULT 1,
    default_pickup_duration_minutes INTEGER NOT NULL DEFAULT 240,  -- окно выдачи авто-боксов
    archived            BOOLEAN NOT NULL DEFAULT FALSE,
    last_used_at        TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_box_templates_partner ON boxes.box_templates (partner_id, archived);

--changeset foodsave:box-schedule-rules
CREATE TABLE boxes.box_schedule_rules (
    id                  UUID PRIMARY KEY,
    partner_id          UUID NOT NULL,
    template_id         UUID NOT NULL REFERENCES boxes.box_templates(id),
    name                VARCHAR(255) NOT NULL,
    cadence             VARCHAR(16) NOT NULL,        -- DAILY, WEEKDAYS, INTERVAL
    weekdays_mask       INTEGER NOT NULL DEFAULT 0,  -- бит 0=Пн ... 6=Вс (для WEEKDAYS)
    interval_days       INTEGER,                     -- для INTERVAL
    run_time            TIME NOT NULL,               -- время запуска (UTC)
    quantity            INTEGER NOT NULL DEFAULT 1,
    start_date          DATE NOT NULL,
    end_date            DATE,
    active              BOOLEAN NOT NULL DEFAULT TRUE,
    next_run_at         TIMESTAMPTZ,
    last_run_at         TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_schedule_rules_partner ON boxes.box_schedule_rules (partner_id);
CREATE INDEX ix_schedule_rules_due     ON boxes.box_schedule_rules (next_run_at) WHERE active = TRUE;

--changeset foodsave:box-schedule-runs
CREATE TABLE boxes.box_schedule_runs (
    id              UUID PRIMARY KEY,
    rule_id         UUID NOT NULL,
    partner_id      UUID NOT NULL,
    ran_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_box_id  UUID,
    status          VARCHAR(12) NOT NULL,            -- SUCCESS, FAILED
    error           TEXT
);
CREATE INDEX ix_schedule_runs_rule ON boxes.box_schedule_runs (rule_id, ran_at DESC);
-- Идемпотентность запуска: одно правило не создаёт дубль за один временной слот
CREATE UNIQUE INDEX uq_schedule_run_slot ON boxes.box_schedule_runs (rule_id, ran_at);

--changeset foodsave:box-change-history
CREATE TABLE boxes.box_change_history (
    id          UUID PRIMARY KEY,
    box_id      UUID NOT NULL,
    partner_id  UUID NOT NULL,
    field       VARCHAR(16) NOT NULL,                -- PRICE, QUANTITY, STATUS
    old_value   VARCHAR(64),
    new_value   VARCHAR(64),
    changed_by  UUID,
    changed_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_box_history_box ON boxes.box_change_history (box_id, changed_at DESC);

--changeset foodsave:box-metrics
CREATE TABLE boxes.box_metrics (
    box_id      UUID PRIMARY KEY,
    partner_id  UUID NOT NULL,
    views       BIGINT NOT NULL DEFAULT 0,
    clicks      BIGINT NOT NULL DEFAULT 0,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_box_metrics_partner ON boxes.box_metrics (partner_id);
