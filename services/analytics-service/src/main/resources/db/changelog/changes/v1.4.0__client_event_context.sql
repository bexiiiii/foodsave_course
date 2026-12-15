--liquibase formatted sql

--changeset foodsave:analytics-client-event-context
-- Immutable mobile event context. No PII is accepted in properties_json.
ALTER TABLE analytics.client_events
    ADD COLUMN IF NOT EXISTS anonymous_id VARCHAR(64),
    ADD COLUMN IF NOT EXISTS platform VARCHAR(16),
    ADD COLUMN IF NOT EXISTS app_version VARCHAR(32),
    ADD COLUMN IF NOT EXISTS schema_version SMALLINT,
    ADD COLUMN IF NOT EXISTS source_surface VARCHAR(64),
    ADD COLUMN IF NOT EXISTS campaign_id VARCHAR(96),
    ADD COLUMN IF NOT EXISTS checkout_id VARCHAR(64),
    ADD COLUMN IF NOT EXISTS notification_id VARCHAR(64),
    ADD COLUMN IF NOT EXISTS experiment_id VARCHAR(96),
    ADD COLUMN IF NOT EXISTS experiment_variant VARCHAR(32),
    ADD COLUMN IF NOT EXISTS properties_json TEXT;

CREATE INDEX IF NOT EXISTS ix_client_events_anonymous
    ON analytics.client_events (anonymous_id, occurred_at);
CREATE INDEX IF NOT EXISTS ix_client_events_checkout
    ON analytics.client_events (checkout_id, occurred_at);
