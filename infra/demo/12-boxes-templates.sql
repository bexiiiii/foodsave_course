-- База: foodsave_boxes
--
-- Шаблоны и расписание автосоздания. Разделы «Box Templates» и «Box Schedule»
-- в кабинете были пустыми, а по ним завязано автоматическое создание боксов.
BEGIN;

INSERT INTO boxes.box_templates
  (id, partner_id, name, category, description, image_url, pickup_rules,
   default_price, default_discount_percent, default_quantity,
   default_pickup_duration_minutes, archived, last_used_at, created_at, updated_at)
VALUES
  ('d0d00000-0000-0000-0000-000000007001','d0d00000-0000-0000-0000-0000000000a1',
   'Вечерний кофе-бокс','coffee','Кофе на вынос и десерт дня',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/624316e6-4d34-40ca-a9f2-51766889adaa.webp',
   'Забрать до закрытия, показать код на кассе',
   1490, 50, 8, 180, FALSE, now() - interval '1 day', now() - interval '30 days', now()),
  ('d0d00000-0000-0000-0000-000000007002','d0d00000-0000-0000-0000-0000000000a1',
   'Десертный набор','dessert','Три десерта из витрины',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000007.webp',
   'Самовывоз, охлаждённый',
   1990, 40, 5, 120, FALSE, now() - interval '4 days', now() - interval '25 days', now()),
  -- Архивный шаблон: список должен уметь их скрывать и показывать.
  ('d0d00000-0000-0000-0000-000000007003','d0d00000-0000-0000-0000-0000000000a1',
   'Летний лимонад','drinks','Сезонный, вернём в июне',
   NULL,'Только навынос',
   890, 30, 10, 90, TRUE, now() - interval '90 days', now() - interval '120 days', now()),
  ('d0d00000-0000-0000-0000-000000007004','d0d00000-0000-0000-0000-0000000000a2',
   'Хлебный вечерний','bakery','Остатки выпечки дня',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/7598f9e8-b963-4b82-abcd-0d926e7ef811.webp',
   'Забрать с 19:00 до закрытия',
   1150, 55, 15, 150, FALSE, now() - interval '2 days', now() - interval '40 days', now()),
  ('d0d00000-0000-0000-0000-000000007005','d0d00000-0000-0000-0000-0000000000a3',
   'Овощной сюрприз','vegetables','Сезонные овощи, 2-3 кг',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/98f9293a-2d30-44d5-8f1d-6685c224bba2.webp',
   'Тяжёлый, возьмите сумку',
   1700, 50, 12, 240, FALSE, now() - interval '3 days', now() - interval '20 days', now())
ON CONFLICT (id) DO UPDATE SET
  name = EXCLUDED.name, archived = EXCLUDED.archived, updated_at = now();

-- Правила автосоздания. cadence — строго из enum Cadence:
-- DAILY | WEEKDAYS (маска дней) | INTERVAL (каждые N дней).
-- weekdays_mask — биты: 1=Пн … 64=Вс, колонка NOT NULL.
INSERT INTO boxes.box_schedule_rules
  (id, partner_id, template_id, name, cadence, weekdays_mask, interval_days, run_time,
   quantity, start_date, end_date, active, next_run_at, last_run_at, created_at, updated_at)
VALUES
  ('d0d00000-0000-0000-0000-000000008001','d0d00000-0000-0000-0000-0000000000a1',
   'd0d00000-0000-0000-0000-000000007001','Кофе-бокс по будням','WEEKDAYS',31,NULL,'18:00',
   8, current_date - 14, NULL, TRUE,
   (current_date + 1 + time '18:00') AT TIME ZONE 'Asia/Almaty',
   (current_date + time '18:00') AT TIME ZONE 'Asia/Almaty',
   now() - interval '14 days', now()),
  ('d0d00000-0000-0000-0000-000000008002','d0d00000-0000-0000-0000-0000000000a1',
   'd0d00000-0000-0000-0000-000000007002','Десерты по выходным','WEEKDAYS',96,NULL,'17:00',
   5, current_date - 30, current_date + 60, TRUE,
   (current_date + 2 + time '17:00') AT TIME ZONE 'Asia/Almaty',
   (current_date - 5 + time '17:00') AT TIME ZONE 'Asia/Almaty',
   now() - interval '30 days', now()),
  -- Выключенное правило: строка должна рисоваться серой, а не пропадать.
  ('d0d00000-0000-0000-0000-000000008003','d0d00000-0000-0000-0000-0000000000a2',
   -- Ежедневное правило днями недели не ограничено: маска «все семь».
   'd0d00000-0000-0000-0000-000000007004','Хлеб каждый день','DAILY',127,1,'19:30',
   15, current_date - 40, NULL, FALSE,
   NULL, (current_date - 3 + time '19:30') AT TIME ZONE 'Asia/Almaty',
   now() - interval '40 days', now())
ON CONFLICT (id) DO UPDATE SET
  active = EXCLUDED.active, next_run_at = EXCLUDED.next_run_at, updated_at = now();

COMMIT;
