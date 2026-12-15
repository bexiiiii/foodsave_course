-- База: foodsave_notifications
--
-- Матрица «событие × канал» для экрана настроек уведомлений и сами
-- уведомления для колокольчика в шапке — там всегда висела цифра 2,
-- но открывать было нечего.
BEGIN;

INSERT INTO notifications.partner_notification_settings
  (partner_id, event_type, channel, enabled, updated_at)
SELECT p.pid::uuid, e.event, c.channel,
       -- SMS выключен везде: он платный, и по умолчанию его не шлют.
       CASE WHEN c.channel = 'SMS' THEN FALSE ELSE e.on_by_default END,
       now()
FROM (VALUES
  ('d0d00000-0000-0000-0000-0000000000a1'),
  ('d0d00000-0000-0000-0000-0000000000a2'),
  ('d0d00000-0000-0000-0000-0000000000a3')
) AS p(pid)
CROSS JOIN (VALUES
  ('ORDER_CREATED',   TRUE),
  ('ORDER_READY',     TRUE),
  ('ORDER_COMPLETED', TRUE),
  ('ORDER_CANCELLED', TRUE),
  ('PAYMENT_FAILED',  TRUE),
  ('PAYOUT_SENT',     TRUE),
  ('REVIEW_CREATED',  TRUE),
  ('BOX_SOLD_OUT',    FALSE),
  ('MARKETING',       FALSE)
) AS e(event, on_by_default)
CROSS JOIN (VALUES ('PUSH'), ('EMAIL'), ('SMS')) AS c(channel)
ON CONFLICT (partner_id, event_type, channel) DO UPDATE SET
  enabled = EXCLUDED.enabled, updated_at = now();

-- Колокольчик. user_id — keycloak-id владельца заведения; значения
-- подставляет seed.sh, они в каждом окружении свои.
INSERT INTO notifications.in_app_notifications
  (id, user_id, template_id, channel, title, body, created_at, read_at)
SELECT ('d0d00000-0000-0000-0000-0000000090' || n.num)::uuid, :'coffee_kc'::uuid,
       -- Канал — строго из enum Channel: PUSH | SMS | EMAIL.
       -- Значения IN_APP там нет, и на нём падал весь список.
       n.template, 'PUSH', n.title, n.body,
       now() - (n.hours || ' hours')::interval,
       CASE WHEN n.unread THEN NULL ELSE now() - interval '1 hour' END
FROM (VALUES
  ('01','ORDER_CREATED','Новый заказ','Заказ #ORD-23C1 на «Surplus Box: Bakery Mix» — 1 150 ₸',1,TRUE),
  ('02','ORDER_READY','Заказ ждёт выдачи','Покупатель придёт с 18:30 до 19:00',3,TRUE),
  ('03','REVIEW_CREATED','Новый отзыв','5 звёзд за «Кофе-бокс вечерний». Ответьте покупателю',20,FALSE),
  ('04','PAYOUT_SENT','Выплата отправлена','4 200 ₸ на счёт KZ***4471, поступят в течение дня',48,FALSE),
  ('05','BOX_SOLD_OUT','Бокс распродан','«Готовый ужин» разобрали за 40 минут',72,FALSE)
) AS n(num, template, title, body, hours, unread)
ON CONFLICT (id) DO NOTHING;

-- Праздники и укороченные дни: экран «График работы» без них выглядит
-- так, будто заведение работает 365 дней одинаково.
COMMIT;
