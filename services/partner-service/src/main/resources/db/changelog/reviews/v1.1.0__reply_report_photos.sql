--liquibase formatted sql

--changeset foodsave:review-reply-and-photos
ALTER TABLE reviews.reviews ADD COLUMN partner_reply    TEXT;
ALTER TABLE reviews.reviews ADD COLUMN partner_reply_at TIMESTAMPTZ;
ALTER TABLE reviews.reviews ADD COLUMN photo_keys       TEXT;   -- comma-separated object-keys из file-service

--changeset foodsave:review-reports
CREATE TABLE reviews.review_reports (
    id            UUID PRIMARY KEY,
    review_id     UUID NOT NULL REFERENCES reviews.reviews(id) ON DELETE CASCADE,
    reporter_id   UUID NOT NULL,
    reporter_role VARCHAR(16) NOT NULL,        -- CUSTOMER, PARTNER
    reason        VARCHAR(32) NOT NULL,        -- SPAM, ABUSE, IRRELEVANT, OTHER
    comment       TEXT,
    status        VARCHAR(16) NOT NULL DEFAULT 'OPEN',  -- OPEN, DISMISSED, ACTIONED
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_by   UUID,
    resolved_at   TIMESTAMPTZ
);
CREATE INDEX ix_review_reports_status ON reviews.review_reports (status, created_at DESC);
CREATE INDEX ix_review_reports_review ON reviews.review_reports (review_id);
