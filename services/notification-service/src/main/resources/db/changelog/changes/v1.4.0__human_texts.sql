--liquibase formatted sql

--changeset foodsave:notification-human-texts
-- Раньше пуш выглядел так: «Ваш заказ #1229b473-9f83-47ea-badc-dec0c36526d8
-- оформлен. Самовывоз: 2026-09-11T18:00:00Z». Uuid и время в UTC человеку
-- ничего не говорят. Теперь в тексте бокс, заведение и местное время,
-- а ссылка на экран уходит отдельным полем deep_link.
INSERT INTO notifications.templates (id, locale, channel, title, body) VALUES
('ORDER_CREATED', 'ru', 'PUSH', 'Заказ оплачен', '{boxTitle} в «{partnerName}». Забрать {pickupWhen}. Код выдачи: {orderCode}'),
('ORDER_CREATED', 'kz', 'PUSH', 'Тапсырыс төленді', '«{partnerName}»: {boxTitle}. Алу уақыты: {pickupWhen}. Беру коды: {orderCode}'),
('ORDER_CREATED', 'en', 'PUSH', 'Order paid', '{boxTitle} at {partnerName}. Pick up {pickupWhen}. Pickup code: {orderCode}'),

('ORDER_READY', 'ru', 'PUSH', 'Заказ собран', '{boxTitle} ждёт вас в «{partnerName}». Покажите QR или код {orderCode}'),
('ORDER_READY', 'kz', 'PUSH', 'Тапсырыс дайын', '«{partnerName}» сізді күтуде: {boxTitle}. QR немесе {orderCode} кодын көрсетіңіз'),
('ORDER_READY', 'en', 'PUSH', 'Order is ready', '{boxTitle} is waiting at {partnerName}. Show the QR or code {orderCode}'),

('ORDER_COMPLETED', 'ru', 'PUSH', 'Заказ выдан', 'Приятного аппетита! {boxTitle} не пропал зря. Оцените «{partnerName}» — это займёт минуту'),
('ORDER_COMPLETED', 'kz', 'PUSH', 'Тапсырыс берілді', 'Ас болсын! {boxTitle} ысырап болмады. «{partnerName}» мекемесін бағалаңыз'),
('ORDER_COMPLETED', 'en', 'PUSH', 'Order picked up', 'Enjoy! {boxTitle} did not go to waste. Rate {partnerName} — it takes a minute'),

('ORDER_CANCELLED', 'ru', 'PUSH', 'Заказ отменён', '{boxTitle} в «{partnerName}» отменён. {refundText}'),
('ORDER_CANCELLED', 'kz', 'PUSH', 'Тапсырыс жойылды', '«{partnerName}»: {boxTitle} жойылды. {refundText}'),
('ORDER_CANCELLED', 'en', 'PUSH', 'Order cancelled', '{boxTitle} at {partnerName} was cancelled. {refundText}'),

('ORDER_EXPIRED', 'ru', 'PUSH', 'Заказ не оплачен', 'Оплата за {boxTitle} не поступила, поэтому мы сняли бронь. Бокс можно заказать снова'),
('ORDER_EXPIRED', 'kz', 'PUSH', 'Тапсырыс төленбеді', '{boxTitle} үшін төлем түспеді, брондау алынды. Қайта тапсырыс беруге болады'),
('ORDER_EXPIRED', 'en', 'PUSH', 'Order not paid', 'We did not receive payment for {boxTitle}, so the reservation was released. You can order again'),

('NEW_BOX_NEARBY', 'ru', 'PUSH', 'Новый бокс рядом', '«{partnerName}» выложил {boxTitle} за {price} ₸ — {distance} от выбранной зоны'),
('NEW_BOX_NEARBY', 'kz', 'PUSH', 'Жақында жаңа бокс', '«{partnerName}»: {boxTitle}, {price} ₸ — таңдалған аймақтан {distance}'),
('NEW_BOX_NEARBY', 'en', 'PUSH', 'New box nearby', '{partnerName} posted {boxTitle} for {price} ₸ — {distance} from your zone'),

('PAYMENT_FAILED', 'ru', 'PUSH', 'Оплата не прошла', 'Банк отклонил оплату. Попробуйте другую карту — бронь держится 15 минут')
ON CONFLICT (id, locale, channel) DO UPDATE
    SET title = EXCLUDED.title, body = EXCLUDED.body, updated_at = now();

--changeset foodsave:notification-inbox-deeplink
-- Куда вести по нажатию на уведомление: foodsave://orders/{id}, foodsave://box/{id}.
ALTER TABLE notifications.in_app_notifications
    ADD COLUMN IF NOT EXISTS deep_link VARCHAR(255);
