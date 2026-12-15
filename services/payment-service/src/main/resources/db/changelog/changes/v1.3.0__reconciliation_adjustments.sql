--liquibase formatted sql

--changeset foodsave:payment-reconciliation
CREATE TABLE payments.reconciliation_runs (
    id           UUID PRIMARY KEY,
    provider     VARCHAR(32) NOT NULL,        -- PAYLINK, KASPI, FREEDOM, HALYK, BANK_TRANSFER
    period_from  TIMESTAMPTZ NOT NULL,
    period_to    TIMESTAMPTZ NOT NULL,
    total        INTEGER NOT NULL DEFAULT 0,
    matched      INTEGER NOT NULL DEFAULT 0,
    unmatched    INTEGER NOT NULL DEFAULT 0,
    failed       INTEGER NOT NULL DEFAULT 0,
    need_review  INTEGER NOT NULL DEFAULT 0,
    created_by   UUID,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE payments.recon_entries (
    id               UUID PRIMARY KEY,
    run_id           UUID NOT NULL REFERENCES payments.reconciliation_runs(id) ON DELETE CASCADE,
    internal_tx_id   UUID,                     -- payments.payments.id
    provider_tx_id   VARCHAR(128),
    internal_amount  NUMERIC(12,2),
    provider_amount  NUMERIC(12,2),
    diff             NUMERIC(12,2),
    status           VARCHAR(16) NOT NULL DEFAULT 'UNMATCHED',  -- MATCHED, UNMATCHED, FAILED, NEED_REVIEW, MATCHED_MANUAL, RESOLVED
    comment          TEXT,
    resolved_by      UUID,
    resolved_at      TIMESTAMPTZ,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_recon_entries_run ON payments.recon_entries (run_id, status);

--changeset foodsave:payment-manual-adjustments
-- Лог ручных финансовых корректировок (Manual Correction, screen 87).
CREATE TABLE payments.manual_adjustments (
    id            UUID PRIMARY KEY,
    partner_id    UUID,
    order_id      UUID,
    amount        NUMERIC(12,2) NOT NULL,
    direction     CHAR(1) NOT NULL,           -- C credit / D debit
    reason        TEXT NOT NULL,
    ledger_entry_id UUID,
    created_by    UUID,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_manual_adj_partner ON payments.manual_adjustments (partner_id, created_at DESC);
