--liquibase formatted sql

--changeset foodsave:admin-inbox
CREATE TABLE analytics.admin_inbox (
    id              UUID PRIMARY KEY,
    event_type      VARCHAR(64) NOT NULL,         -- PARTNER_PENDING_MODERATION | PAYOUT_REQUESTED | SECURITY_ALERT | FRAUD_SIGNAL | DISPUTE_OPEN | SLA_BREACH
    severity        VARCHAR(16) NOT NULL,         -- INFO | WARNING | CRITICAL
    resource_type   VARCHAR(64),
    resource_id     UUID,
    title           VARCHAR(255) NOT NULL,
    body            TEXT,
    assigned_to     UUID,
    status          VARCHAR(16) NOT NULL DEFAULT 'OPEN',
                                                  -- OPEN | ACKED | RESOLVED | DISMISSED
    resolved_by     UUID,
    resolved_at     TIMESTAMPTZ,
    note            TEXT,
    metadata        JSONB,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_admin_inbox_open ON analytics.admin_inbox (created_at DESC) WHERE status = 'OPEN';
CREATE INDEX ix_admin_inbox_severity ON analytics.admin_inbox (severity, created_at DESC) WHERE status = 'OPEN';
