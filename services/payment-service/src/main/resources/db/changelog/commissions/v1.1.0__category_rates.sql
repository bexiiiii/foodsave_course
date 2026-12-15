--liquibase formatted sql

--changeset foodsave:commission-category-rates
CREATE TABLE commissions.category_overrides (
    category_id  UUID PRIMARY KEY,
    rate_percent NUMERIC(5,2) NOT NULL,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by   UUID
);

--changeset foodsave:commission-history-category-id
ALTER TABLE commissions.commission_history ADD COLUMN category_id UUID;
