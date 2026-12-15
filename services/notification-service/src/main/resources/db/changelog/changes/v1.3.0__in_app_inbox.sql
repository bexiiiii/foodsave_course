--liquibase formatted sql

--changeset foodsave:notification-in-app-inbox
CREATE TABLE notifications.in_app_notifications (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL,
    template_id VARCHAR(64),
    channel     VARCHAR(16) NOT NULL,
    title       VARCHAR(500),
    body        TEXT NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    read_at     TIMESTAMPTZ
);

CREATE INDEX ix_in_app_notifications_user_created
    ON notifications.in_app_notifications (user_id, created_at DESC);

CREATE INDEX ix_in_app_notifications_unread
    ON notifications.in_app_notifications (user_id, created_at DESC)
    WHERE read_at IS NULL;
