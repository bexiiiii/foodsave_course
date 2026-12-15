--liquibase formatted sql

--changeset foodsave:order-init-schema
CREATE SCHEMA IF NOT EXISTS orders;

--changeset foodsave:order-init-tables
CREATE TABLE orders.orders (
    id                      UUID PRIMARY KEY,
    customer_id             UUID NOT NULL,
    partner_id              UUID NOT NULL,
    box_id                  UUID NOT NULL,
    quantity                INTEGER NOT NULL DEFAULT 1,
    total_amount            NUMERIC(12, 2) NOT NULL,
    partner_amount          NUMERIC(12, 2) NOT NULL,
    platform_amount         NUMERIC(12, 2) NOT NULL,
    commission_rate         NUMERIC(5, 2) NOT NULL,
    status                  VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    order_code              VARCHAR(8),
    order_code_hash         VARCHAR(64),
    order_code_expires_at   TIMESTAMPTZ,
    pickup_window_start     TIMESTAMPTZ NOT NULL,
    pickup_window_end       TIMESTAMPTZ NOT NULL,
    payment_id              UUID,
    locale                  VARCHAR(5) NOT NULL DEFAULT 'ru',
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at            TIMESTAMPTZ,
    cancelled_at            TIMESTAMPTZ
);

CREATE INDEX ix_orders_customer ON orders.orders (customer_id, created_at DESC);
CREATE INDEX ix_orders_partner  ON orders.orders (partner_id, created_at DESC);
CREATE INDEX ix_orders_status   ON orders.orders (status);

-- Один и тот же код заказа не может действовать у одного партнёра одновременно
CREATE UNIQUE INDEX uq_orders_active_code ON orders.orders (partner_id, order_code)
    WHERE status IN ('CONFIRMED', 'READY');

--changeset foodsave:order-outbox-and-audit
CREATE TABLE orders.outbox (
    id              UUID PRIMARY KEY,
    exchange        VARCHAR(100) NOT NULL,
    routing_key     VARCHAR(200) NOT NULL,
    event_type      VARCHAR(100) NOT NULL,
    payload         TEXT NOT NULL,
    status          VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempt_count   INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_error      TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    sent_at         TIMESTAMPTZ
);
CREATE INDEX ix_outbox_pending ON orders.outbox (next_attempt_at) WHERE status = 'PENDING';

CREATE TABLE orders.audit_log (
    id              UUID PRIMARY KEY,
    actor_user_id   UUID,
    actor_role      VARCHAR(50) NOT NULL,
    action          VARCHAR(100) NOT NULL,
    resource_type   VARCHAR(100),
    resource_id     UUID,
    before_data     JSONB,
    after_data      JSONB,
    ip_address      VARCHAR(45),
    user_agent      TEXT,
    success         BOOLEAN NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_resource ON orders.audit_log (resource_type, resource_id, created_at DESC);
