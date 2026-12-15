--liquibase formatted sql

--changeset foodsave:analytics-push-deliveries
-- Дошедшие до FCM пуши покупателям (событие push.sent от notification-service).
-- Лежат рядом с client_events и order_facts, чтобы отчёт «отправлено → открыто →
-- заказ за 24 часа» считался одним запросом. notification_id — id строки во входящих;
-- его же приложение присылает в событии открытия пуша.
CREATE TABLE IF NOT EXISTS analytics.push_deliveries (
    notification_id UUID PRIMARY KEY,
    user_id         UUID        NOT NULL,
    template_id     VARCHAR(64),
    campaign_id     VARCHAR(96),
    broadcast_id    UUID,
    title           VARCHAR(255),
    devices         INTEGER     NOT NULL DEFAULT 1,
    sent_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_push_deliveries_sent ON analytics.push_deliveries (sent_at DESC);
CREATE INDEX IF NOT EXISTS ix_push_deliveries_user ON analytics.push_deliveries (user_id, sent_at DESC);
