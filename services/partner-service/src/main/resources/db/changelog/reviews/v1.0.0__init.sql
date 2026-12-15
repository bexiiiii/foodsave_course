--liquibase formatted sql

--changeset foodsave:review-init-schema
CREATE SCHEMA IF NOT EXISTS reviews;

--changeset foodsave:review-init-tables
CREATE TABLE reviews.reviews (
    id              UUID PRIMARY KEY,
    order_id        UUID NOT NULL,
    customer_id     UUID NOT NULL,
    partner_id      UUID NOT NULL,
    rating          SMALLINT NOT NULL CHECK (rating BETWEEN 1 AND 5),
    text            TEXT,
    status          VARCHAR(16) NOT NULL DEFAULT 'PUBLISHED',
                                                      -- PUBLISHED | PENDING | REJECTED | DELETED
    moderation_note TEXT,
    moderated_by    UUID,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_review_per_order UNIQUE (order_id)
);
CREATE INDEX ix_reviews_partner ON reviews.reviews (partner_id, created_at DESC) WHERE status = 'PUBLISHED';
CREATE INDEX ix_reviews_customer ON reviews.reviews (customer_id, created_at DESC);

CREATE TABLE reviews.partner_rating_cache (
    partner_id      UUID PRIMARY KEY,
    avg_rating      NUMERIC(3, 2) NOT NULL DEFAULT 0,
    review_count    INTEGER NOT NULL DEFAULT 0,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

--changeset foodsave:review-banned-words
CREATE TABLE reviews.banned_words (
    id          UUID PRIMARY KEY,
    word        VARCHAR(100) NOT NULL UNIQUE,
    locale      VARCHAR(5) NOT NULL DEFAULT 'ru',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
