--liquibase formatted sql

--changeset foodsave:user-favorites
CREATE TABLE users.user_favorites (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES users.users(id) ON DELETE CASCADE,
    target_type     VARCHAR(16) NOT NULL,        -- PARTNER | BOX
    target_id       UUID NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_user_favorite UNIQUE (user_id, target_type, target_id)
);
CREATE INDEX ix_user_favorites_user ON users.user_favorites (user_id, created_at DESC);

--changeset foodsave:user-notification-preferences
CREATE TABLE users.notification_preferences (
    user_id              UUID PRIMARY KEY REFERENCES users.users(id) ON DELETE CASCADE,
    push_enabled         BOOLEAN NOT NULL DEFAULT TRUE,
    sms_enabled          BOOLEAN NOT NULL DEFAULT TRUE,
    email_enabled        BOOLEAN NOT NULL DEFAULT TRUE,
    geo_push_enabled     BOOLEAN NOT NULL DEFAULT TRUE,
    marketing_enabled    BOOLEAN NOT NULL DEFAULT FALSE,
    quiet_hours_start    TIME,                       -- например 22:00
    quiet_hours_end      TIME,                       -- например 08:00
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);
