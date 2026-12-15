--liquibase formatted sql

--changeset foodsave:loyalty-bonus-rules
CREATE TABLE loyalty.bonus_rules (
    id                     SMALLINT PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    point_to_kzt           NUMERIC(10,2) NOT NULL DEFAULT 1.00,   -- 1 бонус = X тенге
    cashback_percent       NUMERIC(5,2)  NOT NULL DEFAULT 5.00,   -- % от заказа возвращается бонусами
    max_pay_percent        NUMERIC(5,2)  NOT NULL DEFAULT 50.00,  -- макс. доля заказа оплатой бонусами
    expiry_days            INTEGER       NOT NULL DEFAULT 365,
    first_order_bonus      INTEGER       NOT NULL DEFAULT 0,
    referral_inviter_bonus INTEGER       NOT NULL DEFAULT 0,
    referral_invitee_bonus INTEGER       NOT NULL DEFAULT 0,
    updated_by             UUID,
    updated_at             TIMESTAMPTZ   NOT NULL DEFAULT now()
);
INSERT INTO loyalty.bonus_rules (id) VALUES (1) ON CONFLICT (id) DO NOTHING;

--changeset foodsave:loyalty-referral-campaigns
CREATE TABLE loyalty.referral_campaigns (
    id              UUID PRIMARY KEY,
    name            VARCHAR(255) NOT NULL,
    inviter_bonus   INTEGER NOT NULL,
    invitee_bonus   INTEGER NOT NULL,
    audience        VARCHAR(64) NOT NULL DEFAULT 'ALL',
    starts_at       TIMESTAMPTZ NOT NULL,
    ends_at         TIMESTAMPTZ,
    active          BOOLEAN NOT NULL DEFAULT TRUE,
    created_by      UUID,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_referral_campaigns_active ON loyalty.referral_campaigns (active, starts_at, ends_at);
