--liquibase formatted sql

--changeset foodsave:notification-delivery-attribution
-- Чтобы «отправлено» сводилось с «открыто»: к строке журнала доставки —
-- id строки во входящих (его же приложение возвращает в событии открытия пуша),
-- кампания и рассылка.
ALTER TABLE notifications.delivery_log
    ADD COLUMN IF NOT EXISTS notification_id UUID,
    ADD COLUMN IF NOT EXISTS campaign_id VARCHAR(96),
    ADD COLUMN IF NOT EXISTS broadcast_id UUID;

CREATE INDEX IF NOT EXISTS ix_delivery_log_notification
    ON notifications.delivery_log (notification_id) WHERE notification_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_delivery_log_campaign
    ON notifications.delivery_log (campaign_id, sent_at DESC) WHERE campaign_id IS NOT NULL;
