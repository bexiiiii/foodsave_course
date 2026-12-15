--liquibase formatted sql

--changeset foodsave:notification-inbox-broadcast-link
-- Рассылка теперь пишет во входящие всем покупателям, а не только тем, у кого
-- включены пуши. Связь строки входящих с рассылкой даёт админке
-- «Прочитали N из M».
ALTER TABLE notifications.in_app_notifications
    ADD COLUMN IF NOT EXISTS broadcast_id UUID;
CREATE INDEX IF NOT EXISTS ix_in_app_notifications_broadcast
    ON notifications.in_app_notifications (broadcast_id)
    WHERE broadcast_id IS NOT NULL;
