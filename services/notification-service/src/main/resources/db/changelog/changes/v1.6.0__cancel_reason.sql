--liquibase formatted sql

--changeset foodsave:notification-cancel-reason
-- Отмена заведением: покупателю показываем причину. {refundText} остаётся пустым
-- для наличных — обещать возврат на карту по ним нельзя.
INSERT INTO notifications.templates (id, locale, channel, title, body) VALUES
('ORDER_CANCELLED', 'ru', 'PUSH', 'Заказ отменён', '{boxTitle} в «{partnerName}» отменён. {reasonText}{refundText}'),
('ORDER_CANCELLED', 'kz', 'PUSH', 'Тапсырыс жойылды', '«{partnerName}»: {boxTitle} жойылды. {reasonText}{refundText}'),
('ORDER_CANCELLED', 'en', 'PUSH', 'Order cancelled', '{boxTitle} at {partnerName} was cancelled. {reasonText}{refundText}')
ON CONFLICT (id, locale, channel) DO UPDATE
    SET title = EXCLUDED.title, body = EXCLUDED.body, updated_at = now();
