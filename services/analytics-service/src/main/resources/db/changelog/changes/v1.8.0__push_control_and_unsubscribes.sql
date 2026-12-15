--liquibase formatted sql

--changeset foodsave:analytics-push-control-group
-- held = true — контрольная группа: пуш прошёл все проверки, но намеренно не отправлен.
-- По этим строкам считаются заказы «без пуша» для сравнения с получившими.
ALTER TABLE analytics.push_deliveries
    ADD COLUMN IF NOT EXISTS held BOOLEAN NOT NULL DEFAULT FALSE;

--changeset foodsave:analytics-push-unsubscribes
-- Покупатель выключил маркетинговые пуши (все или тип: FAVORITES, NEARBY, PROMO).
-- В отчёте отписка относится к последнему пушу за 24 часа до неё.
CREATE TABLE IF NOT EXISTS analytics.push_unsubscribes (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID        NOT NULL,
    types           VARCHAR(64) NOT NULL,
    unsubscribed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_push_unsubscribes_user ON analytics.push_unsubscribes (user_id, unsubscribed_at);
