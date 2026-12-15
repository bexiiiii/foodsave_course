--liquibase formatted sql

--changeset foodsave:notification-platform-settings
-- Выключатели типов уведомлений на всю платформу (админка → «Уведомления»).
-- Нет строки — тип включён.
CREATE TABLE IF NOT EXISTS notifications.platform_notification_settings (
    type        VARCHAR(64) PRIMARY KEY,
    enabled     BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by  UUID
);

--changeset foodsave:notification-delivery-log-recent-index
-- Журнал доставки в админке: последние N записей без фильтра.
CREATE INDEX IF NOT EXISTS ix_delivery_log_sent_at ON notifications.delivery_log (sent_at DESC);
CREATE INDEX IF NOT EXISTS ix_user_devices_token ON notifications.user_devices (fcm_token);

--changeset foodsave:notification-partner-pushes-v2
-- Пуши FoodSave Partner: скоро выдача, новый отзыв, бокс распродан, выплата.
INSERT INTO notifications.templates (id, locale, channel, title, body) VALUES
('PARTNER_PICKUP_SOON', 'ru', 'PUSH', 'Скоро выдача · {orderNumber}', '{boxTitle}: покупатель придёт {pickupWhen}. Соберите заказ заранее'),
('PARTNER_REVIEW_RECEIVED', 'ru', 'PUSH', 'Новый отзыв: {rating} из 5', '{snippet}'),
('PARTNER_BOX_SOLD_OUT', 'ru', 'PUSH', 'Бокс распродан', '«{boxTitle}» закончился. Выставьте ещё, если остались продукты'),
('PARTNER_PAYOUT_STATUS', 'ru', 'PUSH', '{title}', '{text}')
ON CONFLICT (id, locale, channel) DO UPDATE
    SET title = EXCLUDED.title, body = EXCLUDED.body, updated_at = now();
