--liquibase formatted sql

--changeset foodsave:notification-new-box-ab-tests
-- Campaign name is also put into the deep link. The client attaches it to
-- box-view, checkout and purchase events, so the BI conversion is attributable.
INSERT INTO notifications.templates (id, locale, channel, title, body) VALUES
('NEW_BOX_LUNCH_A', 'ru', 'PUSH', 'Новые боксы на обед рядом', '«{partnerName}»: {boxTitle} сегодня за {price} ₸. Заберите в удобное окно'),
('NEW_BOX_LUNCH_B', 'ru', 'PUSH', 'Обед по выгодной цене', '«{partnerName}»: {boxTitle} за {price} ₸. Боксы разбирают сегодня'),
('NEW_BOX_LUNCH_C', 'ru', 'PUSH', 'На обед осталось немного', '«{partnerName}»: {boxTitle}. Осталось мало, {distance} от выбранной зоны'),
('NEW_BOX_EVENING_A', 'ru', 'PUSH', 'Вечером можно забрать выгодно', '«{partnerName}»: {boxTitle} за {price} ₸. Самовывоз сегодня'),
('NEW_BOX_EVENING_B', 'ru', 'PUSH', 'Осталось немного боксов рядом', '«{partnerName}»: {boxTitle}, {distance} от выбранной зоны'),
('NEW_BOX_EVENING_C', 'ru', 'PUSH', 'Что забрать сегодня?', '«{partnerName}»: {boxTitle} за {price} ₸. Не дайте еде пропасть')
ON CONFLICT (id, locale, channel) DO UPDATE
SET title = EXCLUDED.title, body = EXCLUDED.body, updated_at = now();

--changeset foodsave:notification-new-box-ab-tests-fallback-locales
INSERT INTO notifications.templates (id, locale, channel, title, body)
SELECT id, 'en', channel, title, body FROM notifications.templates
WHERE id LIKE 'NEW_BOX_LUNCH_%' OR id LIKE 'NEW_BOX_EVENING_%'
ON CONFLICT (id, locale, channel) DO NOTHING;
