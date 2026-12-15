--liquibase formatted sql

--changeset foodsave:notification-peak-digest-send-time
-- Время подборки в пик (обед/вечер) из админки, «HH:mm» по Алматы.
-- NULL — время из foodsave.notification.peak.*; у остальных типов не используется.
ALTER TABLE notifications.platform_notification_settings
    ADD COLUMN IF NOT EXISTS send_time VARCHAR(5);

--changeset foodsave:notification-peak-digest-templates
-- Одна персональная подборка на окно вместо пуша на каждый новый бокс.
-- {pickupUntil} — «до 21:00» / «с 19:00 до 21:00», {moreText} — « · ещё 2 рядом»
-- или пусто; оба собираются в коде на языке пуша.
INSERT INTO notifications.templates (id, locale, channel, title, body) VALUES
('PEAK_DIGEST_LUNCH', 'ru', 'PUSH', 'Обед со скидкой рядом',
    '{partnerName}: {boxTitle} за {price} ₸ {pickupUntil}{moreText}'),
('PEAK_DIGEST_LUNCH', 'kz', 'PUSH', 'Түскі ас жеңілдікпен, жақын жерде',
    '{partnerName}: {boxTitle} — {price} ₸, {pickupUntil}{moreText}'),
('PEAK_DIGEST_LUNCH', 'en', 'PUSH', 'Lunch deal nearby',
    '{partnerName}: {boxTitle} for {price} ₸ {pickupUntil}{moreText}'),
('PEAK_DIGEST_EVENING', 'ru', 'PUSH', 'Ужин со скидкой рядом',
    '{partnerName}: {boxTitle} за {price} ₸ {pickupUntil}{moreText}'),
('PEAK_DIGEST_EVENING', 'kz', 'PUSH', 'Кешкі ас жеңілдікпен, жақын жерде',
    '{partnerName}: {boxTitle} — {price} ₸, {pickupUntil}{moreText}'),
('PEAK_DIGEST_EVENING', 'en', 'PUSH', 'Dinner deal nearby',
    '{partnerName}: {boxTitle} for {price} ₸ {pickupUntil}{moreText}')
ON CONFLICT (id, locale, channel) DO UPDATE
    SET title = EXCLUDED.title, body = EXCLUDED.body, updated_at = now();
