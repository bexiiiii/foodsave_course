--liquibase formatted sql

--changeset foodsave:saved-cards
-- Сохранённые карты покупателя. PAN НЕ хранится (PCI DSS) —
-- только токен от Paylink + маскированные метаданные для UI.
CREATE TABLE payments.saved_cards (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL,
    paylink_card_token  VARCHAR(128) NOT NULL,        -- transaction.credit_card.token
    brand               VARCHAR(32),                  -- VISA | MASTERCARD | ...
    last4               VARCHAR(4)  NOT NULL,
    bin                 VARCHAR(8),
    exp_month           SMALLINT,
    exp_year            SMALLINT,
    holder              VARCHAR(128),
    issuer_country      VARCHAR(2),
    is_default          BOOLEAN NOT NULL DEFAULT FALSE,
    is_active           BOOLEAN NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_saved_card_token UNIQUE (user_id, paylink_card_token)
);
CREATE INDEX ix_saved_cards_user ON payments.saved_cards (user_id) WHERE is_active = TRUE;
-- Только одна default-карта на пользователя
CREATE UNIQUE INDEX uq_saved_card_default ON payments.saved_cards (user_id)
    WHERE is_default = TRUE AND is_active = TRUE;
