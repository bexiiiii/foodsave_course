--liquibase formatted sql

--changeset foodsave:loyalty-init-schema
CREATE SCHEMA IF NOT EXISTS loyalty;

--changeset foodsave:loyalty-score-and-achievements
CREATE TABLE loyalty.user_scores (
    user_id            UUID PRIMARY KEY,
    points             BIGINT NOT NULL DEFAULT 0,
    food_saved_grams   BIGINT NOT NULL DEFAULT 0,
    orders_completed   INTEGER NOT NULL DEFAULT 0,
    level              VARCHAR(32) NOT NULL DEFAULT 'NEWCOMER',
    referral_code      VARCHAR(16) NOT NULL UNIQUE,
    referred_by        UUID,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE loyalty.score_events (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL,
    order_id        UUID,
    delta_points    INTEGER NOT NULL,
    reason          VARCHAR(64) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_score_event_per_order UNIQUE (order_id, reason)
);
CREATE INDEX ix_score_events_user ON loyalty.score_events (user_id, created_at DESC);

CREATE TABLE loyalty.user_achievements (
    user_id         UUID NOT NULL,
    achievement_id  VARCHAR(64) NOT NULL,
    awarded_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, achievement_id)
);

--changeset foodsave:loyalty-promocodes
CREATE TABLE loyalty.promocodes (
    id                  UUID PRIMARY KEY,
    code                VARCHAR(64) NOT NULL UNIQUE,
    type                VARCHAR(16) NOT NULL,
    value               NUMERIC(12, 2) NOT NULL,
    min_order_amount    NUMERIC(12, 2),
    max_uses            INTEGER,
    uses_count          INTEGER NOT NULL DEFAULT 0,
    valid_from          TIMESTAMPTZ NOT NULL DEFAULT now(),
    valid_to            TIMESTAMPTZ,
    partner_id          UUID,
    is_active           BOOLEAN NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by          UUID
);
CREATE INDEX ix_promocodes_active ON loyalty.promocodes (is_active, valid_to);

CREATE TABLE loyalty.promocode_usages (
    id              UUID PRIMARY KEY,
    promocode_id    UUID NOT NULL REFERENCES loyalty.promocodes(id) ON DELETE CASCADE,
    user_id         UUID NOT NULL,
    order_id        UUID,
    discount_amount NUMERIC(12, 2) NOT NULL,
    used_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_promo_user_order UNIQUE (promocode_id, user_id, order_id)
);
CREATE INDEX ix_promo_usages_user ON loyalty.promocode_usages (user_id, used_at DESC);
