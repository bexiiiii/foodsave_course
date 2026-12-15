-- База: foodsave_partners
--
-- Астана: до этого там был только Green Market, и лента в городе пустовала.
--   f1 Пекарня Тандыр     — пекарня, два бокса
--   f2 Coffee Boom Туран  — кофейня, работает через полночь, два бокса
--   f3 Мадлен             — кондитерская, один бокс
--   f4 Суши Мастер        — ресторан до 02:00, один бокс
--   f5 Small Республики   — супермаркет круглосуточно, два бокса
-- Своих аккаунтов у заведений нет: keycloak_user_id — заглушки.
BEGIN;

INSERT INTO partners.partners
  (id, keycloak_user_id, foodsave_id, name, slug, city_id, status, address,
   latitude, longitude, geo_point, locale, is_active, logo_url, rating_cached, rating_count, created_at, updated_at)
SELECT v.id, v.kc, v.fsid, v.name, v.slug, 'd0d00000-0000-0000-0000-000000000002', 'ACTIVE', v.addr,
       v.lat, v.lng, ST_SetSRID(ST_MakePoint(v.lng, v.lat), 4326)::geography, 'ru', TRUE,
       'https://api.dev.foodsave.kz/api/v1/files/partner-images/' || v.logo || '.webp', v.rating, v.cnt,
       now() - v.age, now()
FROM (VALUES
  ('d0d00000-0000-0000-0000-0000000000f1'::uuid, 'e0e00000-0000-0000-0000-0000000000f1'::uuid, 'FS-100021',
   'Пекарня Тандыр', 'tandyr-bakery-astana', 'пр. Кабанбай батыра 11, Астана', 51.12660000, 71.42870000,
   'c0c00000-0000-0000-0000-000000000001', 4.70, 22, interval '35 days'),
  ('d0d00000-0000-0000-0000-0000000000f2'::uuid, 'e0e00000-0000-0000-0000-0000000000f2'::uuid, 'FS-100022',
   'Coffee Boom Туран', 'coffee-boom-turan', 'пр. Туран 37, Астана', 51.13250000, 71.40360000,
   'c0c00000-0000-0000-0000-000000000002', 4.50, 41, interval '50 days'),
  ('d0d00000-0000-0000-0000-0000000000f3'::uuid, 'e0e00000-0000-0000-0000-0000000000f3'::uuid, 'FS-100023',
   'Мадлен', 'madlen-astana', 'ул. Достык 5, Астана', 51.12760000, 71.42500000,
   'c0c00000-0000-0000-0000-000000000004', 4.90, 17, interval '20 days'),
  ('d0d00000-0000-0000-0000-0000000000f4'::uuid, 'e0e00000-0000-0000-0000-0000000000f4'::uuid, 'FS-100024',
   'Суши Мастер', 'sushi-master-astana', 'ул. Сыганак 29, Астана', 51.12190000, 71.43020000,
   'c0c00000-0000-0000-0000-000000000005', 4.30, 12, interval '15 days'),
  ('d0d00000-0000-0000-0000-0000000000f5'::uuid, 'e0e00000-0000-0000-0000-0000000000f5'::uuid, 'FS-100025',
   'Small Республики', 'small-respubliki', 'пр. Республики 24, Астана', 51.16530000, 71.43090000,
   'c0c00000-0000-0000-0000-000000000003', 4.10, 8, interval '70 days')
) AS v(id, kc, fsid, name, slug, addr, lat, lng, logo, rating, cnt, age)
ON CONFLICT (id) DO UPDATE SET
  name = EXCLUDED.name, address = EXCLUDED.address, city_id = EXCLUDED.city_id,
  latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude, geo_point = EXCLUDED.geo_point,
  status = 'ACTIVE', is_active = TRUE, logo_url = EXCLUDED.logo_url, updated_at = now();

INSERT INTO partners.partner_categories (partner_id, category_slug) VALUES
  ('d0d00000-0000-0000-0000-0000000000f1', 'bakery'),
  ('d0d00000-0000-0000-0000-0000000000f2', 'cafe'),
  ('d0d00000-0000-0000-0000-0000000000f3', 'confectionery'),
  ('d0d00000-0000-0000-0000-0000000000f4', 'restaurant'),
  ('d0d00000-0000-0000-0000-0000000000f5', 'supermarket')
ON CONFLICT DO NOTHING;

INSERT INTO partners.partner_availability (partner_id, accepting_orders, updated_at)
SELECT id, TRUE, now() FROM partners.partners WHERE id::text LIKE 'd0d00000-0000-0000-0000-0000000000f%'
ON CONFLICT (partner_id) DO UPDATE SET accepting_orders = TRUE, temp_close_until = NULL;

INSERT INTO partners.partner_hours (partner_id, day_of_week, working, open_time, close_time)
SELECT t.pid, d.dow, TRUE, t.open_t, t.close_t
FROM (VALUES
  ('d0d00000-0000-0000-0000-0000000000f1'::uuid, '07:00'::time, '23:00'::time),
  ('d0d00000-0000-0000-0000-0000000000f2'::uuid, '08:00'::time, '02:00'::time),
  ('d0d00000-0000-0000-0000-0000000000f3'::uuid, '09:00'::time, '22:00'::time),
  ('d0d00000-0000-0000-0000-0000000000f4'::uuid, '11:00'::time, '02:00'::time),
  -- Круглосуточный: чтобы ночью в городе оставалось что показать.
  ('d0d00000-0000-0000-0000-0000000000f5'::uuid, '00:00'::time, '24:00'::time)
) AS t(pid, open_t, close_t)
CROSS JOIN generate_series(1, 7) AS d(dow)
ON CONFLICT (partner_id, day_of_week) DO UPDATE
  SET working = EXCLUDED.working, open_time = EXCLUDED.open_time, close_time = EXCLUDED.close_time;

-- Обложки и галереи — из уже загруженных картинок.
UPDATE partners.partners p SET
    cover_url  = 'https://api.dev.foodsave.kz/api/v1/files/partner-images/' || c.cover || '.webp',
    photo_urls = c.photos::jsonb,
    updated_at = now()
FROM (VALUES
  ('d0d00000-0000-0000-0000-0000000000f1'::uuid, 'c0c00000-0000-0000-0000-000000000104',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000104.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/7598f9e8-b963-4b82-abcd-0d926e7ef811.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000001.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000f2'::uuid, 'c0c00000-0000-0000-0000-000000000101',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000101.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/624316e6-4d34-40ca-a9f2-51766889adaa.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000004.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000f3'::uuid, 'c0c00000-0000-0000-0000-000000000107',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000107.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000006.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000f4'::uuid, 'c0c00000-0000-0000-0000-000000000108',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000108.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/85cc0bc4-840a-4bff-8a48-ace9532a206d.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000f5'::uuid, 'c0c00000-0000-0000-0000-000000000106',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000106.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/98f9293a-2d30-44d5-8f1d-6685c224bba2.webp"]')
) AS c(id, cover, photos)
WHERE p.id = c.id;

COMMIT;
