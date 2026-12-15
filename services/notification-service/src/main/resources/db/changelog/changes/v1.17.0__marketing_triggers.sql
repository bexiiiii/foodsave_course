--liquibase formatted sql

--changeset foodsave:notification-marketing-trigger-templates
-- Маркетинговые пуши с конкретикой вместо общих слов: заведение, бокс, цена и до
-- скольки забрать. {pickupUntil} — «до 21:00» / «с 19:00 до 21:00» на языке пуша,
-- {left} — сколько боксов осталось.
INSERT INTO notifications.templates (id, locale, channel, title, body) VALUES
-- Любимое заведение выставило бокс
('FAVORITE_PARTNER_RESTOCKED', 'ru', 'PUSH', '«{partnerName}» выставил новый бокс',
    '{boxTitle} за {price} ₸ — забрать {pickupUntil}'),
('FAVORITE_PARTNER_RESTOCKED', 'kz', 'PUSH', '«{partnerName}» жаңа бокс шығарды',
    '{boxTitle} — {price} ₸, алып кету уақыты: {pickupUntil}'),
('FAVORITE_PARTNER_RESTOCKED', 'en', 'PUSH', '{partnerName} has a new box',
    '{boxTitle} for {price} ₸ — pick up {pickupUntil}'),
-- Брошенная корзина
('CART_REMINDER', 'ru', 'PUSH', 'Бокс ещё ждёт вас',
    '{boxTitle} в «{partnerName}» за {price} ₸ — осталось {left}, забрать {pickupUntil}'),
('CART_REMINDER', 'kz', 'PUSH', 'Бокс әлі сізді күтіп тұр',
    '«{partnerName}»: {boxTitle} — {price} ₸, қалғаны: {left}, алып кету: {pickupUntil}'),
('CART_REMINDER', 'en', 'PUSH', 'Your box is still waiting',
    '{boxTitle} at {partnerName} for {price} ₸ — {left} left, pick up {pickupUntil}'),
-- Через час после выдачи
('REVIEW_REQUEST', 'ru', 'PUSH', 'Как вам «{boxTitle}»?',
    'Оцените заказ в «{partnerName}» — это займёт несколько секунд и поможет другим выбрать'),
('REVIEW_REQUEST', 'kz', 'PUSH', '«{boxTitle}» ұнады ма?',
    '«{partnerName}» тапсырысын бағалаңыз — бірнеше секунд қана, басқаларға таңдауға көмектеседі'),
('REVIEW_REQUEST', 'en', 'PUSH', 'How was {boxTitle}?',
    'Rate your order at {partnerName} — it takes a few seconds and helps others choose'),
-- Через 2–3 дня после выдачи
('REORDER_SUGGESTION', 'ru', 'PUSH', 'Повторим? «{partnerName}» снова с боксами',
    '{boxTitle} за {price} ₸ — забрать {pickupUntil}'),
('REORDER_SUGGESTION', 'kz', 'PUSH', 'Қайталаймыз ба? «{partnerName}» тағы бокс ұсынады',
    '{boxTitle} — {price} ₸, алып кету: {pickupUntil}'),
('REORDER_SUGGESTION', 'en', 'PUSH', 'Same again? {partnerName} has boxes today',
    '{boxTitle} for {price} ₸ — pick up {pickupUntil}'),
-- Возврат на 7 / 14 / 30 день: конкретный бокс рядом
('DAY7_NO_REPEAT', 'ru', 'PUSH', 'Сегодня рядом: {boxTitle} за {price} ₸',
    '«{partnerName}» — забрать {pickupUntil}'),
('DAY7_NO_REPEAT', 'kz', 'PUSH', 'Бүгін жақын жерде: {boxTitle} — {price} ₸',
    '«{partnerName}», алып кету: {pickupUntil}'),
('DAY7_NO_REPEAT', 'en', 'PUSH', 'Near you today: {boxTitle} for {price} ₸',
    '{partnerName} — pick up {pickupUntil}'),
('DAY14_NO_REPEAT', 'ru', 'PUSH', '{boxTitle} за {price} ₸ — недалеко от вас',
    '«{partnerName}» отдаёт со скидкой, забрать {pickupUntil}'),
('DAY14_NO_REPEAT', 'kz', 'PUSH', '{boxTitle} — {price} ₸, сізге жақын жерде',
    '«{partnerName}» жеңілдікпен береді, алып кету: {pickupUntil}'),
('DAY14_NO_REPEAT', 'en', 'PUSH', '{boxTitle} for {price} ₸ — not far from you',
    '{partnerName} is offering it at a discount, pick up {pickupUntil}'),
('DAY30_DORMANT', 'ru', 'PUSH', 'Давно не виделись. Сегодня — {boxTitle} за {price} ₸',
    '«{partnerName}», забрать {pickupUntil}'),
('DAY30_DORMANT', 'kz', 'PUSH', 'Көптен көріспедік. Бүгін — {boxTitle}, {price} ₸',
    '«{partnerName}», алып кету: {pickupUntil}'),
('DAY30_DORMANT', 'en', 'PUSH', 'Long time no see. Today: {boxTitle} for {price} ₸',
    '{partnerName} — pick up {pickupUntil}'),
-- Подборка к привычному часу заказов
('PEAK_DIGEST_HABIT', 'ru', 'PUSH', 'К вашему обычному времени',
    '{partnerName}: {boxTitle} за {price} ₸ {pickupUntil}{moreText}'),
('PEAK_DIGEST_HABIT', 'kz', 'PUSH', 'Әдеттегі уақытыңызға',
    '{partnerName}: {boxTitle} — {price} ₸, {pickupUntil}{moreText}'),
('PEAK_DIGEST_HABIT', 'en', 'PUSH', 'Right on your usual time',
    '{partnerName}: {boxTitle} for {price} ₸ {pickupUntil}{moreText}')
ON CONFLICT (id, locale, channel) DO UPDATE
    SET title = EXCLUDED.title, body = EXCLUDED.body, updated_at = now();
