--liquibase formatted sql

--changeset foodsave:support-init-schema
CREATE SCHEMA IF NOT EXISTS support;

--changeset foodsave:support-tickets
-- Тикет = обращение в поддержку. Диспут по заказу — это тикет с category=DISPUTE и order_id.
CREATE TABLE support.tickets (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL,
    partner_id      UUID,
    order_id        UUID,
    category        VARCHAR(24) NOT NULL DEFAULT 'GENERAL',  -- GENERAL, DISPUTE, PAYMENT, BONUS, OTHER
    reason          VARCHAR(48),                             -- PLACE_CLOSED, NOT_GIVEN, COMPOSITION, STALE, ...
    subject         VARCHAR(255) NOT NULL,
    status          VARCHAR(20) NOT NULL DEFAULT 'OPEN',     -- OPEN, IN_PROGRESS, WAITING_USER, RESOLVED, CLOSED
    assigned_admin_id UUID,
    sla_due_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_reply_at   TIMESTAMPTZ
);
CREATE INDEX ix_tickets_user    ON support.tickets (user_id, created_at DESC);
CREATE INDEX ix_tickets_status  ON support.tickets (status, created_at DESC);
CREATE INDEX ix_tickets_partner ON support.tickets (partner_id, created_at DESC);
CREATE INDEX ix_tickets_order   ON support.tickets (order_id);
-- Один открытый диспут на заказ
CREATE UNIQUE INDEX uq_open_dispute_per_order ON support.tickets (order_id)
    WHERE category = 'DISPUTE' AND status NOT IN ('RESOLVED', 'CLOSED');

--changeset foodsave:support-ticket-messages
CREATE TABLE support.ticket_messages (
    id            UUID PRIMARY KEY,
    ticket_id     UUID NOT NULL REFERENCES support.tickets(id) ON DELETE CASCADE,
    author_type   VARCHAR(12) NOT NULL,            -- USER, SUPPORT, SYSTEM
    author_id     UUID,
    body          TEXT NOT NULL,
    internal      BOOLEAN NOT NULL DEFAULT FALSE,  -- internal=true НЕ виден клиенту
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_ticket_messages_ticket ON support.ticket_messages (ticket_id, created_at);

--changeset foodsave:support-refund-requests
CREATE TABLE support.refund_requests (
    id                    UUID PRIMARY KEY,
    order_id              UUID NOT NULL,
    user_id               UUID NOT NULL,
    partner_id            UUID,
    amount_requested_cents BIGINT NOT NULL,
    reason                VARCHAR(48) NOT NULL,
    description           TEXT,
    photo_keys            TEXT,                    -- object-keys из file-service, ≤ 3, comma-separated
    status                VARCHAR(16) NOT NULL DEFAULT 'NEW',
                                                   -- NEW, UNDER_REVIEW, NEEDS_INFO, APPROVED, REJECTED, REFUNDED, CLOSED
    decision_type         VARCHAR(12),             -- FULL, PARTIAL, REJECT
    approved_amount_cents BIGINT,
    return_bonuses        BOOLEAN NOT NULL DEFAULT FALSE,
    decision_comment      TEXT,
    decision_internal     BOOLEAN NOT NULL DEFAULT FALSE,
    assigned_admin_id     UUID,
    decided_by            UUID,
    decided_at            TIMESTAMPTZ,
    sla_due_at            TIMESTAMPTZ,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_refunds_status  ON support.refund_requests (status, created_at DESC);
CREATE INDEX ix_refunds_user    ON support.refund_requests (user_id, created_at DESC);
CREATE INDEX ix_refunds_partner ON support.refund_requests (partner_id, created_at DESC);
-- Один незакрытый refund-request на заказ
CREATE UNIQUE INDEX uq_open_refund_per_order ON support.refund_requests (order_id)
    WHERE status NOT IN ('REJECTED', 'REFUNDED', 'CLOSED');

--changeset foodsave:support-audit
CREATE TABLE support.support_audit (
    id              UUID PRIMARY KEY,
    actor_id        UUID,
    actor_role      VARCHAR(50) NOT NULL,
    action          VARCHAR(100) NOT NULL,
    resource_type   VARCHAR(50) NOT NULL,
    resource_id     UUID NOT NULL,
    comment         TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_support_audit_resource ON support.support_audit (resource_type, resource_id, created_at DESC);
