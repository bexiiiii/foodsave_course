--liquibase formatted sql

--changeset foodsave:notification-day0-template
-- Зарегистрировался и не купил — самый первый шаг воронки реактивации.
INSERT INTO notifications.templates (id, locale, channel, title, body) VALUES
('DAY0_NO_PURCHASE', 'ru', 'PUSH', 'Посмотрите сегодняшние предложения',
    'Рядом с вами уже есть FoodSave боксы — самое время выбрать первый'),
('DAY0_NO_PURCHASE', 'kz', 'PUSH', 'Бүгінгі ұсыныстарды қараңыз',
    'Маңайыңызда FoodSave боксалары бар — біріншісін таңдап көріңіз'),
('DAY0_NO_PURCHASE', 'en', 'PUSH', 'Check out today''s offers',
    'There are already FoodSave boxes near you — a good time to pick your first one')
ON CONFLICT (id, locale, channel) DO UPDATE
    SET title = EXCLUDED.title, body = EXCLUDED.body, updated_at = now();
