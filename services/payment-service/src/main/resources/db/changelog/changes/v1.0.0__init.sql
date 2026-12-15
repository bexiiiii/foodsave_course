--liquibase formatted sql

--changeset foodsave:payment-init-schema
CREATE SCHEMA IF NOT EXISTS payments;

--changeset foodsave:payments
CREATE TABLE payments.payments (
    id                       UUID PRIMARY KEY,
    order_id                 UUID NOT NULL,
    customer_id              UUID NOT NULL,
    partner_id               UUID NOT NULL,
    amount                   NUMERIC(12, 2) NOT NULL,
    currency                 CHAR(3) NOT NULL DEFAULT 'KZT',
    partner_amount           NUMERIC(12, 2) NOT NULL,
    platform_amount          NUMERIC(12, 2) NOT NULL,
    commission_rate          NUMERIC(5, 2) NOT NULL,
    status                   VARCHAR(16) NOT NULL DEFAULT 'PENDING',
                                                       -- PENDING|REDIRECT|SUCCESS|FAILED|REFUNDED|EXPIRED
    gateway                  VARCHAR(32) NOT NULL DEFAULT 'paylink',
    gateway_transaction_id   VARCHAR(128),             -- transaction.uid из Paylink
    gateway_tracking_id      VARCHAR(128),             -- наш UUID, передаётся как tracking_id
    redirect_url             VARCHAR(1024),
    failure_code             VARCHAR(64),
    failure_message          VARCHAR(500),
    initiated_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at             TIMESTAMPTZ,
    refunded_at              TIMESTAMPTZ
);
CREATE INDEX ix_payments_order      ON payments.payments (order_id);
CREATE INDEX ix_payments_partner    ON payments.payments (partner_id, initiated_at DESC);
CREATE INDEX ix_payments_status     ON payments.payments (status, initiated_at DESC);
CREATE UNIQUE INDEX uq_payments_gateway_tx ON payments.payments (gateway, gateway_transaction_id)
    WHERE gateway_transaction_id IS NOT NULL;

--changeset foodsave:payments-webhook-dedup
CREATE TABLE payments.webhook_events (
    id                     UUID PRIMARY KEY,
    gateway                VARCHAR(32) NOT NULL,
    external_event_id      VARCHAR(128) NOT NULL,     -- transaction.uid+status (для дедупа)
    payload                JSONB NOT NULL,
    received_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    processed_at           TIMESTAMPTZ,
    CONSTRAINT uq_webhook_event UNIQUE (gateway, external_event_id)
);

--changeset foodsave:payout-accounts
CREATE TABLE payments.partner_payout_accounts (
    id              UUID PRIMARY KEY,
    partner_id      UUID NOT NULL UNIQUE,
    bank_name       VARCHAR(255) NOT NULL,
    iban            VARCHAR(34)  NOT NULL,
    bin             VARCHAR(12)  NOT NULL,
    beneficiary     VARCHAR(255) NOT NULL,
    currency        CHAR(3)      NOT NULL DEFAULT 'KZT',
    is_verified     BOOLEAN      NOT NULL DEFAULT FALSE,
    verified_by     UUID,
    verified_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

--changeset foodsave:partner-ledger
CREATE TABLE payments.partner_ledger (
    id                  UUID PRIMARY KEY,
    partner_id          UUID NOT NULL,
    entry_type          VARCHAR(24) NOT NULL,
                                          -- ORDER_CREDIT | REFUND_DEBIT | PAYOUT_DEBIT | ADJUSTMENT | FEE
    amount              NUMERIC(12, 2) NOT NULL,    -- положительное; знак из direction
    direction           CHAR(1) NOT NULL,           -- 'C' credit | 'D' debit
    related_order_id    UUID,
    related_payment_id  UUID,
    related_payout_id   UUID,
    available_at        TIMESTAMPTZ NOT NULL,       -- T+3 для ORDER_CREDIT
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    note                VARCHAR(500)
);
CREATE INDEX ix_ledger_partner_time   ON payments.partner_ledger (partner_id, created_at);
CREATE INDEX ix_ledger_partner_avail  ON payments.partner_ledger (partner_id, available_at);
-- идемпотентность: один CREDIT/REFUND_DEBIT на (order, type)
CREATE UNIQUE INDEX uq_ledger_order_type ON payments.partner_ledger (related_order_id, entry_type)
    WHERE related_order_id IS NOT NULL;

--changeset foodsave:partner-payouts
CREATE TABLE payments.partner_payouts (
    id                 UUID PRIMARY KEY,
    partner_id         UUID NOT NULL,
    amount             NUMERIC(12, 2) NOT NULL,
    fee                NUMERIC(12, 2) NOT NULL DEFAULT 0,
    net_amount         NUMERIC(12, 2) NOT NULL,
    status             VARCHAR(16) NOT NULL DEFAULT 'REQUESTED',
                                                    -- REQUESTED | APPROVED | PAID | REJECTED | FAILED
    payout_account_id  UUID NOT NULL REFERENCES payments.partner_payout_accounts(id),
    requested_by       UUID NOT NULL,
    approved_by        UUID,
    bank_reference     VARCHAR(255),
    reject_reason      VARCHAR(500),
    requested_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    processed_at       TIMESTAMPTZ
);
CREATE INDEX ix_payouts_status   ON payments.partner_payouts (status, requested_at);
CREATE UNIQUE INDEX uq_payouts_active ON payments.partner_payouts (partner_id)
    WHERE status IN ('REQUESTED', 'APPROVED');

--changeset foodsave:payments-idempotency
CREATE TABLE payments.idempotency_keys (
    id           UUID PRIMARY KEY,
    actor_id     UUID NOT NULL,
    key          VARCHAR(128) NOT NULL,
    endpoint     VARCHAR(64) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response     TEXT NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_idempotency UNIQUE (actor_id, endpoint, key)
);
