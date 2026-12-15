-- База: foodsave_boxes
--
-- Боксы новых заведений (16-venues.sql). У каждого три фото и категории блюд.
-- У Магнума и Плов Центра боксов нет специально: заведение без боксов
-- тоже должно быть на карте и в списке — с нулём на пине.
BEGIN;

SET TIME ZONE 'Asia/Almaty';
-- PostGIS в этой базе установлен в схему boxes.
SET search_path = boxes, public;

INSERT INTO boxes.boxes
  (id, partner_id, title, description, price, original_price, quantity_available, quantity_total,
   pickup_window_start, pickup_window_end, pickup_from, pickup_to, pricing_mode, discount_percent,
   image_url, image_urls, status, hidden, dietary_tags, food_categories, partner_name, geo_point,
   created_at, updated_at)
SELECT b.id, b.pid, b.title, b.descr, b.price, b.orig, b.qty, b.qty,
       date_trunc('day', now()) + interval '10 hours',
       greatest(date_trunc('day', now()) + interval '26 hours', now() + interval '4 hours'),
       '10:00', '02:00', 'MANUAL', round((1 - b.price / b.orig) * 100),
       b.cover, b.urls::jsonb, 'AVAILABLE', FALSE, b.diet, b.cats, b.pname,
       ST_SetSRID(ST_MakePoint(b.lng, b.lat), 4326)::geography,
       now() - b.age, now()
FROM (VALUES
  ('d0d00000-0000-0000-0000-0000000000c7'::uuid, 'd0d00000-0000-0000-0000-0000000000e1'::uuid,
   'Выпечка дня', 'Круассаны, булочки с корицей и слойки — всё, что испекли сегодня. 5–7 штук.',
   900.00, 2000.00, 6, ARRAY['vegetarian'], ARRAY['pastry','bread'], 'Бахор Бейкери', 69.7402, 42.5281, interval '2 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/aa1709e7-06fc-43b8-9375-496cf2418cbf.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/aa1709e7-06fc-43b8-9375-496cf2418cbf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000002.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000007.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000c8'::uuid, 'd0d00000-0000-0000-0000-0000000000e1'::uuid,
   'Хлеб и лепёшки', 'Две буханки на закваске и тандырные лепёшки.',
   600.00, 1400.00, 10, ARRAY['vegan','halal'], ARRAY['bread'], 'Бахор Бейкери', 69.7402, 42.5281, interval '3 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/7598f9e8-b963-4b82-abcd-0d926e7ef811.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/7598f9e8-b963-4b82-abcd-0d926e7ef811.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000005.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000001.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000c9'::uuid, 'd0d00000-0000-0000-0000-0000000000e2'::uuid,
   'Кофе + десерт', 'Любой кофе 0.3 и десерт дня: чизкейк, брауни или тирамису.',
   1200.00, 2600.00, 8, ARRAY['vegetarian'], ARRAY['coffee','dessert'], 'Кофейня Бариста', 69.7350, 42.5249, interval '1 hour',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/624316e6-4d34-40ca-a9f2-51766889adaa.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/624316e6-4d34-40ca-a9f2-51766889adaa.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000004.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000008.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000cb'::uuid, 'd0d00000-0000-0000-0000-0000000000e2'::uuid,
   'Сэндвич-бокс', 'Два сэндвича с курицей и салат. Готово к обеду или ужину.',
   1100.00, 2400.00, 5, ARRAY['halal'], ARRAY['ready'], 'Кофейня Бариста', 69.7350, 42.5249, interval '4 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/85cc0bc4-840a-4bff-8a48-ace9532a206d.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/85cc0bc4-840a-4bff-8a48-ace9532a206d.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000b.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000c.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000ca'::uuid, 'd0d00000-0000-0000-0000-0000000000e4'::uuid,
   'Торт-сюрприз', 'Кусочки тортов и пирожные из витрины — 4–6 штук.',
   1500.00, 3500.00, 4, ARRAY['vegetarian'], ARRAY['dessert'], 'Сладкая жизнь', 69.7420, 42.5230, interval '5 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000003.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000006.webp"]'),
  -- Ещё боксы старым заведениям, чтобы лента и карточки были не из двух строк.
  ('d0d00000-0000-0000-0000-0000000000cc'::uuid, 'd0d00000-0000-0000-0000-0000000000a1'::uuid,
   'Завтрак-бокс', 'Сэндвич с яйцом, йогурт с гранолой и фильтр-кофе.',
   1300.00, 2900.00, 6, ARRAY['vegetarian'], ARRAY['ready','coffee'], 'Coffee Original', 76.889709, 43.238949, interval '6 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/85cc0bc4-840a-4bff-8a48-ace9532a206d.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/85cc0bc4-840a-4bff-8a48-ace9532a206d.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000003.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000b.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000cd'::uuid, 'd0d00000-0000-0000-0000-0000000000a2'::uuid,
   'Пироги и самса', 'Самса с мясом, пирожки с картошкой и капустой — 6 штук.',
   800.00, 1900.00, 9, ARRAY['halal'], ARRAY['pastry','ready'], 'Пекарня на Абая', 76.915, 43.2401, interval '7 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/aa1709e7-06fc-43b8-9375-496cf2418cbf.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/aa1709e7-06fc-43b8-9375-496cf2418cbf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000005.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000002.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000ce'::uuid, 'd0d00000-0000-0000-0000-0000000000a3'::uuid,
   'Фруктовый бокс', 'Бананы, яблоки, груши и цитрусы с небольшими дефектами кожуры. Около 3 кг.',
   1200.00, 2800.00, 12, ARRAY['vegan','gluten_free'], ARRAY['fruits'], 'Green Market', 71.4704, 51.1605, interval '8 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/98f9293a-2d30-44d5-8f1d-6685c224bba2.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/98f9293a-2d30-44d5-8f1d-6685c224bba2.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000a.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000009.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000cf'::uuid, 'd0d00000-0000-0000-0000-0000000000a3'::uuid,
   'Молочный набор', 'Кефир, творог, йогурты и сыр с коротким сроком — съесть за 2 дня.',
   1400.00, 3100.00, 7, ARRAY['vegetarian'], ARRAY['dairy'], 'Green Market', 71.4704, 51.1605, interval '9 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000008.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000c.webp"]'),
  ('d0d00000-0000-0000-0000-00000000c010'::uuid, 'd0d00000-0000-0000-0000-0000000000e1'::uuid,
   'Сладкая выпечка', 'Эклеры, трубочки со сгущёнкой и песочное печенье.',
   1000.00, 2300.00, 5, ARRAY['vegetarian'], ARRAY['pastry','dessert'], 'Бахор Бейкери', 69.7402, 42.5281, interval '30 minutes',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000004.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000001.webp"]')
) AS b(id, pid, title, descr, price, orig, qty, diet, cats, pname, lng, lat, age, cover, urls)
ON CONFLICT (id) DO UPDATE SET
  title = EXCLUDED.title, description = EXCLUDED.description,
  price = EXCLUDED.price, original_price = EXCLUDED.original_price,
  quantity_available = EXCLUDED.quantity_total, quantity_total = EXCLUDED.quantity_total,
  pickup_window_start = EXCLUDED.pickup_window_start, pickup_window_end = EXCLUDED.pickup_window_end,
  image_url = EXCLUDED.image_url, image_urls = EXCLUDED.image_urls,
  status = 'AVAILABLE', hidden = FALSE,
  dietary_tags = EXCLUDED.dietary_tags, food_categories = EXCLUDED.food_categories,
  partner_name = EXCLUDED.partner_name, geo_point = EXCLUDED.geo_point, updated_at = now();

INSERT INTO boxes.box_items (id, box_id, menu_item_id, name_snapshot, price_snapshot, quantity) VALUES
  ('d0d00000-0000-0000-0000-000000000f11', 'd0d00000-0000-0000-0000-0000000000c7', 'd0d00000-0000-0000-0000-0000000000b1', 'Круассан классический', 450.00, 3),
  ('d0d00000-0000-0000-0000-000000000f12', 'd0d00000-0000-0000-0000-0000000000c7', 'd0d00000-0000-0000-0000-0000000000b3', 'Булочка с корицей', 350.00, 2),
  ('d0d00000-0000-0000-0000-000000000f13', 'd0d00000-0000-0000-0000-0000000000c8', 'd0d00000-0000-0000-0000-0000000000b4', 'Хлеб на закваске', 500.00, 2),
  ('d0d00000-0000-0000-0000-000000000f14', 'd0d00000-0000-0000-0000-0000000000c8', 'd0d00000-0000-0000-0000-0000000000b5', 'Тандырная лепёшка', 200.00, 2),
  ('d0d00000-0000-0000-0000-000000000f15', 'd0d00000-0000-0000-0000-0000000000c9', 'd0d00000-0000-0000-0000-0000000000b2', 'Капучино 0.3', 1100.00, 1),
  ('d0d00000-0000-0000-0000-000000000f16', 'd0d00000-0000-0000-0000-0000000000c9', 'd0d00000-0000-0000-0000-0000000000b6', 'Чизкейк', 1500.00, 1),
  ('d0d00000-0000-0000-0000-000000000f17', 'd0d00000-0000-0000-0000-0000000000cb', 'd0d00000-0000-0000-0000-0000000000b7', 'Сэндвич с курицей', 900.00, 2),
  ('d0d00000-0000-0000-0000-000000000f18', 'd0d00000-0000-0000-0000-0000000000cb', 'd0d00000-0000-0000-0000-0000000000b8', 'Салат овощной', 600.00, 1),
  ('d0d00000-0000-0000-0000-000000000f19', 'd0d00000-0000-0000-0000-0000000000ca', 'd0d00000-0000-0000-0000-0000000000b9', 'Пирожное «Картошка»', 450.00, 2),
  ('d0d00000-0000-0000-0000-000000000f1a', 'd0d00000-0000-0000-0000-0000000000ca', 'd0d00000-0000-0000-0000-0000000000ba', 'Кусочек «Наполеона»', 900.00, 2)
  ,('d0d00000-0000-0000-0000-000000000f1b', 'd0d00000-0000-0000-0000-0000000000cc', 'd0d00000-0000-0000-0000-0000000000bb', 'Сэндвич с яйцом', 1200.00, 1),
  ('d0d00000-0000-0000-0000-000000000f1c', 'd0d00000-0000-0000-0000-0000000000cc', 'd0d00000-0000-0000-0000-0000000000bc', 'Йогурт с гранолой', 900.00, 1),
  ('d0d00000-0000-0000-0000-000000000f1d', 'd0d00000-0000-0000-0000-0000000000cc', 'd0d00000-0000-0000-0000-0000000000b2', 'Фильтр-кофе', 800.00, 1),
  ('d0d00000-0000-0000-0000-000000000f1e', 'd0d00000-0000-0000-0000-0000000000cd', 'd0d00000-0000-0000-0000-0000000000bd', 'Самса с мясом', 450.00, 2),
  ('d0d00000-0000-0000-0000-000000000f1f', 'd0d00000-0000-0000-0000-0000000000cd', 'd0d00000-0000-0000-0000-0000000000be', 'Пирожок с картошкой', 250.00, 4),
  ('d0d00000-0000-0000-0000-000000000f20', 'd0d00000-0000-0000-0000-0000000000ce', 'd0d00000-0000-0000-0000-0000000000bf', 'Фрукты сезонные, кг', 900.00, 3),
  ('d0d00000-0000-0000-0000-000000000f21', 'd0d00000-0000-0000-0000-0000000000cf', 'd0d00000-0000-0000-0000-0000000000c0', 'Кефир 1 л', 650.00, 1),
  ('d0d00000-0000-0000-0000-000000000f22', 'd0d00000-0000-0000-0000-0000000000cf', 'd0d00000-0000-0000-0000-0000000000c1', 'Творог 400 г', 900.00, 1),
  ('d0d00000-0000-0000-0000-000000000f23', 'd0d00000-0000-0000-0000-0000000000cf', 'd0d00000-0000-0000-0000-0000000000c2', 'Йогурт питьевой', 400.00, 3),
  ('d0d00000-0000-0000-0000-000000000f24', 'd0d00000-0000-0000-0000-00000000c010', 'd0d00000-0000-0000-0000-0000000000c3', 'Эклер', 400.00, 2),
  ('d0d00000-0000-0000-0000-000000000f25', 'd0d00000-0000-0000-0000-00000000c010', 'd0d00000-0000-0000-0000-0000000000c4', 'Трубочка со сгущёнкой', 350.00, 3)
ON CONFLICT (id) DO UPDATE SET name_snapshot = EXCLUDED.name_snapshot,
  price_snapshot = EXCLUDED.price_snapshot, quantity = EXCLUDED.quantity;

COMMIT;
