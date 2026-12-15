-- База: foodsave_boxes
--
-- Боксы заведений Астаны (24-astana-venues.sql). Окно выдачи — с 10:00 до 02:00
-- следующего дня, как у остальных демо-боксов.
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
  ('d0d00000-0000-0000-0000-00000000c020'::uuid, 'd0d00000-0000-0000-0000-0000000000f1'::uuid,
   'Тандырный набор', 'Тандырные лепёшки, самса и баурсаки вечерней выпечки.',
   700.00, 1700.00, 8, ARRAY['halal'], ARRAY['bread','pastry'], 'Пекарня Тандыр', 71.4287, 51.1266, interval '1 hour',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/7598f9e8-b963-4b82-abcd-0d926e7ef811.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/7598f9e8-b963-4b82-abcd-0d926e7ef811.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000005.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000001.webp"]'),
  ('d0d00000-0000-0000-0000-00000000c021'::uuid, 'd0d00000-0000-0000-0000-0000000000f1'::uuid,
   'Выпечка к чаю', 'Круассаны, слойки с вишней и булочки с маком — 6 штук.',
   950.00, 2200.00, 6, ARRAY['vegetarian'], ARRAY['pastry'], 'Пекарня Тандыр', 71.4287, 51.1266, interval '3 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/aa1709e7-06fc-43b8-9375-496cf2418cbf.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/aa1709e7-06fc-43b8-9375-496cf2418cbf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000002.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000007.webp"]'),
  ('d0d00000-0000-0000-0000-00000000c022'::uuid, 'd0d00000-0000-0000-0000-0000000000f2'::uuid,
   'Кофе + десерт', 'Капучино 0.3 и десерт дня: чизкейк, брауни или медовик.',
   1300.00, 2800.00, 10, ARRAY['vegetarian'], ARRAY['coffee','dessert'], 'Coffee Boom Туран', 71.4036, 51.1325, interval '2 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/624316e6-4d34-40ca-a9f2-51766889adaa.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/624316e6-4d34-40ca-a9f2-51766889adaa.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000004.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000008.webp"]'),
  ('d0d00000-0000-0000-0000-00000000c023'::uuid, 'd0d00000-0000-0000-0000-0000000000f2'::uuid,
   'Сэндвичи на вечер', 'Два сэндвича: с индейкой и с тунцом.',
   1100.00, 2500.00, 5, ARRAY['halal'], ARRAY['ready'], 'Coffee Boom Туран', 71.4036, 51.1325, interval '5 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/85cc0bc4-840a-4bff-8a48-ace9532a206d.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/85cc0bc4-840a-4bff-8a48-ace9532a206d.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000b.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000c.webp"]'),
  ('d0d00000-0000-0000-0000-00000000c024'::uuid, 'd0d00000-0000-0000-0000-0000000000f3'::uuid,
   'Пирожные ассорти', 'Эклеры, макаронс и кусочки тортов с витрины — 5–7 штук.',
   1600.00, 3800.00, 4, ARRAY['vegetarian'], ARRAY['dessert'], 'Мадлен', 71.425, 51.1276, interval '4 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000003.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000006.webp"]'),
  ('d0d00000-0000-0000-0000-00000000c025'::uuid, 'd0d00000-0000-0000-0000-0000000000f4'::uuid,
   'Роллы дня', 'Сет из 24 роллов: филадельфия, калифорния и запечённые.',
   2500.00, 5600.00, 6, ARRAY[]::text[], ARRAY['ready'], 'Суши Мастер', 71.4302, 51.1219, interval '2 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/85cc0bc4-840a-4bff-8a48-ace9532a206d.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/85cc0bc4-840a-4bff-8a48-ace9532a206d.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000c.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000008.webp"]'),
  ('d0d00000-0000-0000-0000-00000000c026'::uuid, 'd0d00000-0000-0000-0000-0000000000f5'::uuid,
   'Овощи и фрукты', 'Сезонные овощи и фрукты с небольшими дефектами. Около 4 кг.',
   1100.00, 2700.00, 15, ARRAY['vegan','gluten_free'], ARRAY['fruits','vegetables'], 'Small Республики', 71.4309, 51.1653, interval '6 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/98f9293a-2d30-44d5-8f1d-6685c224bba2.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/98f9293a-2d30-44d5-8f1d-6685c224bba2.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000a.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000009.webp"]'),
  ('d0d00000-0000-0000-0000-00000000c027'::uuid, 'd0d00000-0000-0000-0000-0000000000f5'::uuid,
   'Молочка со скидкой', 'Молоко, кефир, сырки и йогурты — срок годности 1–2 дня.',
   1300.00, 3000.00, 9, ARRAY['vegetarian'], ARRAY['dairy'], 'Small Республики', 71.4309, 51.1653, interval '7 hours',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000008.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000c.webp"]')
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
  ('d0d00000-0000-0000-0000-000000000f40', 'd0d00000-0000-0000-0000-00000000c020', 'd0d00000-0000-0000-0000-00000000d040', 'Лепёшка тандырная', 200.00, 3),
  ('d0d00000-0000-0000-0000-000000000f41', 'd0d00000-0000-0000-0000-00000000c020', 'd0d00000-0000-0000-0000-00000000d041', 'Самса с говядиной', 450.00, 2),
  ('d0d00000-0000-0000-0000-000000000f42', 'd0d00000-0000-0000-0000-00000000c021', 'd0d00000-0000-0000-0000-00000000d042', 'Круассан', 450.00, 2),
  ('d0d00000-0000-0000-0000-000000000f43', 'd0d00000-0000-0000-0000-00000000c021', 'd0d00000-0000-0000-0000-00000000d043', 'Слойка с вишней', 400.00, 2),
  ('d0d00000-0000-0000-0000-000000000f44', 'd0d00000-0000-0000-0000-00000000c021', 'd0d00000-0000-0000-0000-00000000d044', 'Булочка с маком', 300.00, 2),
  ('d0d00000-0000-0000-0000-000000000f45', 'd0d00000-0000-0000-0000-00000000c022', 'd0d00000-0000-0000-0000-00000000d045', 'Капучино 0.3', 1200.00, 1),
  ('d0d00000-0000-0000-0000-000000000f46', 'd0d00000-0000-0000-0000-00000000c022', 'd0d00000-0000-0000-0000-00000000d046', 'Чизкейк', 1600.00, 1),
  ('d0d00000-0000-0000-0000-000000000f47', 'd0d00000-0000-0000-0000-00000000c023', 'd0d00000-0000-0000-0000-00000000d047', 'Сэндвич с индейкой', 1300.00, 1),
  ('d0d00000-0000-0000-0000-000000000f48', 'd0d00000-0000-0000-0000-00000000c023', 'd0d00000-0000-0000-0000-00000000d048', 'Сэндвич с тунцом', 1200.00, 1),
  ('d0d00000-0000-0000-0000-000000000f49', 'd0d00000-0000-0000-0000-00000000c024', 'd0d00000-0000-0000-0000-00000000d049', 'Эклер', 500.00, 2),
  ('d0d00000-0000-0000-0000-000000000f4a', 'd0d00000-0000-0000-0000-00000000c024', 'd0d00000-0000-0000-0000-00000000d04a', 'Макаронс', 350.00, 3),
  ('d0d00000-0000-0000-0000-000000000f4b', 'd0d00000-0000-0000-0000-00000000c024', 'd0d00000-0000-0000-0000-00000000d04b', 'Кусочек «Медовика»', 900.00, 1),
  ('d0d00000-0000-0000-0000-000000000f4c', 'd0d00000-0000-0000-0000-00000000c025', 'd0d00000-0000-0000-0000-00000000d04c', 'Филадельфия, 8 шт', 2200.00, 1),
  ('d0d00000-0000-0000-0000-000000000f4d', 'd0d00000-0000-0000-0000-00000000c025', 'd0d00000-0000-0000-0000-00000000d04d', 'Калифорния, 8 шт', 1900.00, 1),
  ('d0d00000-0000-0000-0000-000000000f4e', 'd0d00000-0000-0000-0000-00000000c025', 'd0d00000-0000-0000-0000-00000000d04e', 'Запечённый ролл, 8 шт', 1500.00, 1),
  ('d0d00000-0000-0000-0000-000000000f4f', 'd0d00000-0000-0000-0000-00000000c026', 'd0d00000-0000-0000-0000-00000000d04f', 'Яблоки, кг', 600.00, 2),
  ('d0d00000-0000-0000-0000-000000000f50', 'd0d00000-0000-0000-0000-00000000c026', 'd0d00000-0000-0000-0000-00000000d050', 'Томаты, кг', 900.00, 1),
  ('d0d00000-0000-0000-0000-000000000f51', 'd0d00000-0000-0000-0000-00000000c026', 'd0d00000-0000-0000-0000-00000000d051', 'Бананы, кг', 700.00, 1),
  ('d0d00000-0000-0000-0000-000000000f52', 'd0d00000-0000-0000-0000-00000000c027', 'd0d00000-0000-0000-0000-00000000d052', 'Молоко 1 л', 550.00, 1),
  ('d0d00000-0000-0000-0000-000000000f53', 'd0d00000-0000-0000-0000-00000000c027', 'd0d00000-0000-0000-0000-00000000d053', 'Кефир 1 л', 600.00, 1),
  ('d0d00000-0000-0000-0000-000000000f54', 'd0d00000-0000-0000-0000-00000000c027', 'd0d00000-0000-0000-0000-00000000d054', 'Сырок глазированный', 250.00, 4)
ON CONFLICT (id) DO UPDATE SET name_snapshot = EXCLUDED.name_snapshot,
  price_snapshot = EXCLUDED.price_snapshot, quantity = EXCLUDED.quantity;

COMMIT;
