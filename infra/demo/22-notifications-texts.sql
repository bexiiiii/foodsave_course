-- База: foodsave_notifications
--
-- Уведомления, созданные старыми шаблонами, выглядели так:
-- «Ваш заказ #1229b473-9f83-… оформлен. Самовывоз: 2026-09-11T18:00:00Z».
-- Переписываем их по-человечески и добавляем ссылку на заказ.
BEGIN;

UPDATE notifications.in_app_notifications n
SET title = 'Заказ оплачен',
    body = 'Заказ №' || upper(substr(m[1], 1, 8)) || ' оплачен. Код выдачи: ' || m[3],
    deep_link = 'foodsave://orders/' || m[1]
FROM (
  SELECT id, regexp_match(body, '#([0-9a-f-]{36}) оформлен\. Самовывоз: ([^.]*)\. Код заказа: ([A-Z0-9]*)') AS m
  FROM notifications.in_app_notifications
  WHERE template_id = 'ORDER_CREATED' AND body LIKE 'Ваш заказ #%'
) src
WHERE n.id = src.id AND src.m IS NOT NULL;

UPDATE notifications.in_app_notifications
SET body = 'Приятного аппетита! Оцените заведение — это займёт минуту', title = 'Заказ выдан'
WHERE template_id = 'ORDER_COMPLETED' AND body LIKE 'Вы спасли 0г%';

COMMIT;
