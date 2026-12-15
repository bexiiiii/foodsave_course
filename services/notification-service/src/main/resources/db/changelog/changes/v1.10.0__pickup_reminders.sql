--liquibase formatted sql

--changeset foodsave:notification-pickup-reminders
INSERT INTO notifications.templates (id, locale, channel, title, body) VALUES
('PICKUP_REMINDER_2H', 'ru', 'PUSH', 'Ваш FoodSave ждёт вас',
    '{boxTitle} в «{partnerName}». Самовывоз {pickupWhen}.'),
('PICKUP_REMINDER_2H', 'kz', 'PUSH', 'FoodSave тапсырысыңыз сізді күтуде',
    '«{partnerName}»: {boxTitle}. Алу уақыты: {pickupWhen}.'),
('PICKUP_REMINDER_2H', 'en', 'PUSH', 'Your FoodSave is waiting',
    '{boxTitle} at {partnerName}. Pick up {pickupWhen}.'),

('PICKUP_REMINDER_45M', 'ru', 'PUSH', 'До конца выдачи 45 минут',
    '{boxTitle} в «{partnerName}» ждёт вас. Самовывоз {pickupWhen}.'),
('PICKUP_REMINDER_45M', 'kz', 'PUSH', 'Алу уақытының аяқталуына 45 минут қалды',
    '«{partnerName}»: {boxTitle}. Алу уақыты: {pickupWhen}.'),
('PICKUP_REMINDER_45M', 'en', 'PUSH', '45 minutes left to pick up',
    '{boxTitle} at {partnerName} is waiting. Pick up {pickupWhen}.')
ON CONFLICT (id, locale, channel) DO UPDATE
    SET title = EXCLUDED.title, body = EXCLUDED.body, updated_at = now();
