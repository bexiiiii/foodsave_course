--liquibase formatted sql

--changeset foodsave:admin-moderation-queue
-- Единая очередь модерации (screen 93): партнёры/отзывы/stories/banners/диспуты/документы.
CREATE TABLE admin_platform.moderation_queue (
    id            UUID PRIMARY KEY,
    object_type   VARCHAR(24) NOT NULL,        -- PARTNER, REVIEW, STORY, BANNER, DISPUTE, DOCUMENT, USER_COMPLAINT
    object_id     UUID,
    title         VARCHAR(255) NOT NULL,
    summary       TEXT,
    source_event  VARCHAR(64),
    status        VARCHAR(16) NOT NULL DEFAULT 'OPEN',  -- OPEN, APPROVED, REJECTED, CHANGES_REQUESTED, ASSIGNED
    assigned_to   UUID,
    internal_note TEXT,
    sla_due_at    TIMESTAMPTZ,
    decided_by    UUID,
    decided_at    TIMESTAMPTZ,
    decision_comment TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_modqueue_status ON admin_platform.moderation_queue (status, created_at);
CREATE INDEX ix_modqueue_type ON admin_platform.moderation_queue (object_type, status);
CREATE INDEX ix_modqueue_assignee ON admin_platform.moderation_queue (assigned_to) WHERE status = 'ASSIGNED';

--changeset foodsave:admin-integration-status
-- Снимок состояния интеграций (Integration Center, screen 118) — обновляется по событиям/пингам.
CREATE TABLE admin_platform.integration_status (
    id            UUID PRIMARY KEY,
    section       VARCHAR(16) NOT NULL,        -- POS, PAYMENT, PUSH
    name          VARCHAR(64) NOT NULL,        -- poster, paylink, firebase ...
    status        VARCHAR(16) NOT NULL DEFAULT 'OK',   -- OK, DEGRADED, DOWN
    detail        TEXT,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (section, name)
);
