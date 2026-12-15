--liquibase formatted sql

--changeset foodsave:notification-broadcasts
CREATE TABLE notifications.broadcasts (
    id                UUID PRIMARY KEY,
    template_id       VARCHAR(64) NOT NULL,
    channel           VARCHAR(12) NOT NULL,        -- PUSH, SMS, EMAIL
    locale            VARCHAR(5)  NOT NULL DEFAULT 'ru',
    title             VARCHAR(255),
    body              TEXT,
    audience          VARCHAR(48) NOT NULL DEFAULT 'EXPLICIT',  -- EXPLICIT, ALL, CITY, PARTNER_SUBSCRIBERS, NO_ORDERS, VIP, SEGMENT
    audience_param    VARCHAR(255),                 -- city_id / partner_id / segment key / N days
    explicit_user_ids TEXT,                         -- comma-separated (для EXPLICIT)
    status            VARCHAR(16) NOT NULL DEFAULT 'SCHEDULED', -- SCHEDULED, SENDING, SENT, CANCELLED, FAILED
    scheduled_at      TIMESTAMPTZ NOT NULL,
    recipients_count  INTEGER NOT NULL DEFAULT 0,
    sent_count        INTEGER NOT NULL DEFAULT 0,
    failed_count      INTEGER NOT NULL DEFAULT 0,
    created_by        UUID,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    dispatched_at     TIMESTAMPTZ
);
CREATE INDEX ix_broadcasts_due ON notifications.broadcasts (scheduled_at) WHERE status = 'SCHEDULED';
CREATE INDEX ix_broadcasts_status ON notifications.broadcasts (status, created_at DESC);

--changeset foodsave:partner-notification-settings
CREATE TABLE notifications.partner_notification_settings (
    partner_id   UUID NOT NULL,
    event_type   VARCHAR(48) NOT NULL,   -- NEW_ORDER, BOX_SOLD, REFUND_REQUEST, PAYOUT_DONE, LOW_STOCK, POS_ERROR, NEW_REVIEW
    channel      VARCHAR(12) NOT NULL,   -- PUSH, EMAIL, IN_APP
    enabled      BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (partner_id, event_type, channel)
);
