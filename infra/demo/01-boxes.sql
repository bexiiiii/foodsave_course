-- База: foodsave_boxes
--
-- Витрина пустеет сама собой: поиск отдаёт только боксы, у которых
-- pickup_window_end ещё не наступил, поэтому назавтра после засева
-- /boxes/search возвращает пустой список. Скрипт катит окно выдачи на
-- сегодня и восстанавливает остатки, поэтому его можно (и нужно) гонять
-- повторно — он идемпотентный.
BEGIN;

SET TIME ZONE 'Asia/Almaty';

UPDATE boxes.boxes SET
    pickup_window_start = date_trunc('day', now()) + interval '10 hours',
    -- Окно до 02:00 следующей ночи: витрину проверяют и поздно вечером,
    -- а в 23:00 все демо-боксы разом исчезали — с карты, из списка и
    -- из карточек заведений. Следующий засев в 04:00 катит окно дальше.
    pickup_window_end   = greatest(date_trunc('day', now()) + interval '26 hours',
                                   now() + interval '4 hours'),
    pickup_from = '10:00',
    pickup_to   = '02:00',
    updated_at  = now()
WHERE id::text LIKE 'd0d00000-%';

-- Категории блюд: по ним работают чипсы «Десерты», «Выпечка», «Готовая еда».
UPDATE boxes.boxes SET food_categories = t.cats
FROM (VALUES
  ('d0d00000-0000-0000-0000-0000000000c1'::uuid, ARRAY['pastry','bread']),
  ('d0d00000-0000-0000-0000-0000000000c2'::uuid, ARRAY['coffee','dessert']),
  ('d0d00000-0000-0000-0000-0000000000c3'::uuid, ARRAY['bread']),
  ('d0d00000-0000-0000-0000-0000000000c4'::uuid, ARRAY['dessert','pastry']),
  ('d0d00000-0000-0000-0000-0000000000c5'::uuid, ARRAY['vegetables','fruits']),
  ('d0d00000-0000-0000-0000-0000000000c6'::uuid, ARRAY['ready'])
) AS t(id, cats)
WHERE boxes.boxes.id = t.id;

-- Один бокс держим распроданным намеренно: экран «нет в наличии»
-- тоже нужно на чём-то показывать.
UPDATE boxes.boxes SET quantity_available = quantity_total, status = 'AVAILABLE'
WHERE id::text LIKE 'd0d00000-%' AND id <> 'd0d00000-0000-0000-0000-0000000000c6';

UPDATE boxes.boxes SET quantity_available = 0, status = 'SOLD_OUT'
WHERE id = 'd0d00000-0000-0000-0000-0000000000c6';

-- Галерея: три РАЗНЫХ кадра на бокс. Раньше вторым и третьим кадром
-- подставлялись картинки рекламных баннеров — в карточке это выглядело
-- как чужая реклама внутри фотографий товара.
UPDATE boxes.boxes SET image_urls = m.urls::jsonb, image_url = m.cover
FROM (VALUES
  ('d0d00000-0000-0000-0000-0000000000c1'::uuid,
   'https://api.dev.foodsave.kz/api/v1/files/box-images/aa1709e7-06fc-43b8-9375-496cf2418cbf.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/aa1709e7-06fc-43b8-9375-496cf2418cbf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000001.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000002.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000c2'::uuid,
   'https://api.dev.foodsave.kz/api/v1/files/box-images/624316e6-4d34-40ca-a9f2-51766889adaa.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/624316e6-4d34-40ca-a9f2-51766889adaa.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000003.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000004.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000c3'::uuid,
   'https://api.dev.foodsave.kz/api/v1/files/box-images/7598f9e8-b963-4b82-abcd-0d926e7ef811.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/7598f9e8-b963-4b82-abcd-0d926e7ef811.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000005.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000006.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000c4'::uuid,
   'https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000007.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000008.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000c5'::uuid,
   'https://api.dev.foodsave.kz/api/v1/files/box-images/98f9293a-2d30-44d5-8f1d-6685c224bba2.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/98f9293a-2d30-44d5-8f1d-6685c224bba2.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000009.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000a.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000c6'::uuid,
   'https://api.dev.foodsave.kz/api/v1/files/box-images/85cc0bc4-840a-4bff-8a48-ace9532a206d.webp',
   '["https://api.dev.foodsave.kz/api/v1/files/box-images/85cc0bc4-840a-4bff-8a48-ace9532a206d.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000b.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-00000000000c.webp"]')
) AS m(id, cover, urls)
WHERE boxes.boxes.id = m.id;

-- Зачёркнутая цена в карточке берётся из original_price.
UPDATE boxes.boxes SET original_price = round(price / 0.45, -1)
WHERE id::text LIKE 'd0d00000-%' AND (original_price IS NULL OR original_price <= price);

-- Фильтры «веган / халяль» на витрине должны на чём-то срабатывать.
UPDATE boxes.boxes SET dietary_tags = t.tags
FROM (VALUES
  ('d0d00000-0000-0000-0000-0000000000c1'::uuid, ARRAY['vegetarian']),
  ('d0d00000-0000-0000-0000-0000000000c2'::uuid, ARRAY['vegetarian','lactose_free']),
  ('d0d00000-0000-0000-0000-0000000000c3'::uuid, ARRAY['vegan','halal']),
  ('d0d00000-0000-0000-0000-0000000000c4'::uuid, ARRAY['vegetarian']),
  ('d0d00000-0000-0000-0000-0000000000c5'::uuid, ARRAY['vegan','gluten_free','halal']),
  ('d0d00000-0000-0000-0000-0000000000c6'::uuid, ARRAY['halal'])
) AS t(id, tags)
WHERE boxes.boxes.id = t.id;

COMMIT;
