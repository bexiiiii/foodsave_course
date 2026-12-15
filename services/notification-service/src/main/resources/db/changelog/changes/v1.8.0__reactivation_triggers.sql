--liquibase formatted sql

--changeset foodsave:notification-reactivation-templates
-- Реактивация без работы маркетолога: 7 дней без повторной покупки —
-- лёгкий пинок, 30 дней — «мы вас давно не видели».
INSERT INTO notifications.templates (id, locale, channel, title, body) VALUES
('DAY7_NO_REPEAT', 'ru', 'PUSH', 'Новые предложения рядом',
    'На этой неделе появились свежие боксы недалеко от вас — загляните, пока не разобрали'),
('DAY7_NO_REPEAT', 'kz', 'PUSH', 'Жақын жерде жаңа ұсыныстар',
    'Осы аптада маңайыңызда жаңа боксалар шықты — үлгеріп қалыңыз'),
('DAY7_NO_REPEAT', 'en', 'PUSH', 'New offers nearby',
    'Fresh boxes showed up near you this week — grab one before they''re gone'),

('DAY30_DORMANT', 'ru', 'PUSH', 'Мы давно вас не видели',
    'Сегодня рядом с вами есть предложения — самое время заглянуть в FoodSave снова'),
('DAY30_DORMANT', 'kz', 'PUSH', 'Сізді көрмегенімізге көп болды',
    'Бүгін маңайыңызда ұсыныстар бар — FoodSave-ке тағы да қараңыз'),
('DAY30_DORMANT', 'en', 'PUSH', 'We have not seen you in a while',
    'There are offers near you today — a good time to open FoodSave again')
ON CONFLICT (id, locale, channel) DO UPDATE
    SET title = EXCLUDED.title, body = EXCLUDED.body, updated_at = now();
