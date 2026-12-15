--liquibase formatted sql

--changeset foodsave:notification-favorite-restocked-template
-- Любимое заведение снова выставило боксы — тёплое retention-сообщение,
-- отдельное от общего «новый бокс рядом» (человек уже доверяет заведению).
INSERT INTO notifications.templates (id, locale, channel, title, body) VALUES
('FAVORITE_PARTNER_RESTOCKED', 'ru', 'PUSH', 'Ваше любимое заведение снова радует',
    '«{partnerName}» снова выставил боксы: {boxTitle} за {price} ₸'),
('FAVORITE_PARTNER_RESTOCKED', 'kz', 'PUSH', 'Сүйікті орныңыз тағы да қуантады',
    '«{partnerName}» тағы бокс шығарды: {boxTitle}, {price} ₸'),
('FAVORITE_PARTNER_RESTOCKED', 'en', 'PUSH', 'Your favorite place is at it again',
    '{partnerName} just posted {boxTitle} for {price} ₸')
ON CONFLICT (id, locale, channel) DO UPDATE
    SET title = EXCLUDED.title, body = EXCLUDED.body, updated_at = now();
