--liquibase formatted sql

--changeset foodsave:analytics-client-events
-- Сырьё для product/funnel/attribution-аналитики. Партиционирование по дню (RANGE).
CREATE TABLE analytics.client_events (
    id           UUID NOT NULL DEFAULT gen_random_uuid(),
    user_id      UUID,                         -- NULL для анонимных
    session_id   VARCHAR(64),
    event_type   VARCHAR(48) NOT NULL,         -- APP_OPEN, VIEW_BOX, OPEN_BOX, ADD_CART, CHECKOUT, PURCHASE, REORDER
    object_type  VARCHAR(32),                  -- BOX, PARTNER, PROMO...
    object_id    UUID,
    source       VARCHAR(48),                  -- instagram, tiktok, telegram, google, referral
    utm          VARCHAR(255),
    city_id      UUID,
    occurred_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    event_dow    SMALLINT NOT NULL DEFAULT 0,
    event_hour   SMALLINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id, occurred_at)
) PARTITION BY RANGE (occurred_at);

-- Дефолтная партиция, чтобы вставка работала до настройки помесячных партиций.
CREATE TABLE analytics.client_events_default PARTITION OF analytics.client_events DEFAULT;

CREATE INDEX ix_client_events_type ON analytics.client_events (event_type, occurred_at);
CREATE INDEX ix_client_events_user ON analytics.client_events (user_id, occurred_at);
CREATE INDEX ix_client_events_source ON analytics.client_events (source, occurred_at);
