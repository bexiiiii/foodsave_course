--liquibase formatted sql

--changeset foodsave:adminplatform-schema
CREATE SCHEMA IF NOT EXISTS admin_platform;

--changeset foodsave:adminplatform-roles
CREATE TABLE admin_platform.admin_roles (
    id          UUID PRIMARY KEY,
    name        VARCHAR(64) NOT NULL UNIQUE,
    super_admin BOOLEAN NOT NULL DEFAULT FALSE,   -- столбец Super Admin нельзя ограничить
    built_in    BOOLEAN NOT NULL DEFAULT FALSE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE admin_platform.role_permissions (
    role_id        UUID NOT NULL REFERENCES admin_platform.admin_roles(id) ON DELETE CASCADE,
    permission_key VARCHAR(64) NOT NULL,           -- finance_access, partner_moderation, ...
    PRIMARY KEY (role_id, permission_key)
);

CREATE TABLE admin_platform.admin_users (
    id          UUID PRIMARY KEY,                  -- keycloak subject
    email       VARCHAR(255) NOT NULL,
    role_id     UUID REFERENCES admin_platform.admin_roles(id),
    status      VARCHAR(16) NOT NULL DEFAULT 'INVITED',  -- INVITED, ACTIVE, DEACTIVATED
    last_active TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

--changeset foodsave:adminplatform-roles-seed
INSERT INTO admin_platform.admin_roles (id, name, super_admin, built_in)
VALUES
    (gen_random_uuid(), 'SUPER_ADMIN', TRUE, TRUE),
    (gen_random_uuid(), 'ADMIN', FALSE, TRUE),
    (gen_random_uuid(), 'FINANCE_MANAGER', FALSE, TRUE),
    (gen_random_uuid(), 'MARKETING_MANAGER', FALSE, TRUE),
    (gen_random_uuid(), 'SUPPORT_MANAGER', FALSE, TRUE);

--changeset foodsave:adminplatform-automation
CREATE TABLE admin_platform.automation_rules (
    id                UUID PRIMARY KEY,
    name              VARCHAR(255) NOT NULL,
    trigger_type      VARCHAR(48) NOT NULL,        -- BOX_LOW_STOCK, PARTNER_RATING, INACTIVITY_DAYS, REFUND_RATE, SCHEDULE
    condition_op      VARCHAR(4),                  -- LE, GE, EQ
    condition_value   NUMERIC(12,2),
    action_type       VARCHAR(24) NOT NULL,        -- PUSH, TASK, RISK_FLAG, EMAIL, STATUS_CHANGE
    action_config     TEXT,                        -- JSON (template/audience/target)
    active            BOOLEAN NOT NULL DEFAULT TRUE,
    trigger_count     BIGINT NOT NULL DEFAULT 0,
    last_triggered_at TIMESTAMPTZ,
    created_by        UUID,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_automation_active ON admin_platform.automation_rules (active, trigger_type);

CREATE TABLE admin_platform.automation_executions (
    id           UUID PRIMARY KEY,
    rule_id      UUID NOT NULL,
    object_type  VARCHAR(32),
    object_id    UUID,
    result       VARCHAR(12) NOT NULL,             -- SUCCESS, FAILED
    detail       TEXT,
    dry_run      BOOLEAN NOT NULL DEFAULT FALSE,
    executed_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_automation_exec_rule ON admin_platform.automation_executions (rule_id, executed_at DESC);

--changeset foodsave:adminplatform-fraud
CREATE TABLE admin_platform.fraud_thresholds (
    id          UUID PRIMARY KEY,
    rule_key    VARCHAR(48) NOT NULL UNIQUE,       -- REFUNDS_7D, CANCELLATIONS_7D, MULTI_ACCOUNT_DEVICE
    threshold   NUMERIC(12,2) NOT NULL,
    window_days INTEGER NOT NULL DEFAULT 7,
    enabled     BOOLEAN NOT NULL DEFAULT TRUE,
    updated_by  UUID,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE admin_platform.fraud_signals (
    id            UUID PRIMARY KEY,
    subject_type  VARCHAR(12) NOT NULL,            -- USER, PARTNER, DEVICE
    subject_id    VARCHAR(128) NOT NULL,
    reason        VARCHAR(64) NOT NULL,
    score         INTEGER NOT NULL DEFAULT 0,
    status        VARCHAR(12) NOT NULL DEFAULT 'NEW',  -- NEW, REVIEWING, RESOLVED, BLOCKED, FALSE_POSITIVE
    detail        TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_by   UUID,
    resolved_at   TIMESTAMPTZ,
    resolution_comment TEXT
);
CREATE INDEX ix_fraud_signals_status  ON admin_platform.fraud_signals (status, created_at DESC);
CREATE INDEX ix_fraud_signals_subject ON admin_platform.fraud_signals (subject_type, subject_id);

CREATE TABLE admin_platform.device_links (
    id          UUID PRIMARY KEY,
    device_id   VARCHAR(128) NOT NULL,
    user_id     UUID NOT NULL,
    linked_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (device_id, user_id)
);
CREATE INDEX ix_device_links_device ON admin_platform.device_links (device_id);

--changeset foodsave:adminplatform-audit
CREATE TABLE admin_platform.platform_audit (
    id            UUID PRIMARY KEY,
    actor_id      UUID,
    actor_role    VARCHAR(50) NOT NULL,
    action        VARCHAR(100) NOT NULL,
    resource_type VARCHAR(50) NOT NULL,
    resource_id   VARCHAR(128),
    before_data   TEXT,
    after_data    TEXT,
    comment       TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_platform_audit_resource ON admin_platform.platform_audit (resource_type, resource_id, created_at DESC);
CREATE INDEX ix_platform_audit_actor    ON admin_platform.platform_audit (actor_id, created_at DESC);
