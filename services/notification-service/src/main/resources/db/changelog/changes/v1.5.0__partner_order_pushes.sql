--liquibase formatted sql

--changeset foodsave:notification-partner-order-pushes
-- Пуши приложению FoodSave Partner: новый оплаченный заказ и отмена покупателем.
-- Уходят владельцу и сотрудникам заведения на устройства с app_context = PARTNER_PRO.
INSERT INTO notifications.templates (id, locale, channel, title, body) VALUES
('PARTNER_NEW_ORDER', 'ru', 'PUSH', 'Новый заказ · {orderNumber}', '{boxTitle} × {quantity} на {amount} ₸. Выдача {pickupWhen}'),
('PARTNER_NEW_ORDER', 'kz', 'PUSH', 'Жаңа тапсырыс · {orderNumber}', '{boxTitle} × {quantity}, {amount} ₸. Беру уақыты: {pickupWhen}'),
('PARTNER_NEW_ORDER', 'en', 'PUSH', 'New order · {orderNumber}', '{boxTitle} × {quantity} for {amount} ₸. Pickup {pickupWhen}'),

('PARTNER_ORDER_CANCELLED', 'ru', 'PUSH', 'Заказ отменён · {orderNumber}', 'Покупатель отменил {boxTitle} × {quantity}. Не собирайте его — бокс вернулся в продажу'),
('PARTNER_ORDER_CANCELLED', 'kz', 'PUSH', 'Тапсырыс жойылды · {orderNumber}', 'Сатып алушы {boxTitle} × {quantity} тапсырысын жойды. Бокс қайта сатылымда'),
('PARTNER_ORDER_CANCELLED', 'en', 'PUSH', 'Order cancelled · {orderNumber}', 'The customer cancelled {boxTitle} × {quantity}. Don''t pack it — the box is back on sale')
ON CONFLICT (id, locale, channel) DO UPDATE
    SET title = EXCLUDED.title, body = EXCLUDED.body, updated_at = now();

-- Входящие партнёрского приложения отдельно от входящих покупателя: один
-- человек может быть и сотрудником, и покупателем.
ALTER TABLE notifications.in_app_notifications
    ADD COLUMN IF NOT EXISTS app_context VARCHAR(16) NOT NULL DEFAULT 'CUSTOMER';
CREATE INDEX IF NOT EXISTS ix_in_app_notifications_ctx
    ON notifications.in_app_notifications (user_id, app_context, created_at DESC);
