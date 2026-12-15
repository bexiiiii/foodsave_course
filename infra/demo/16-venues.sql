-- База: foodsave_partners
--
-- Ещё пять заведений, чтобы на карте и в списке было что проверять:
--   Шымкент — рядом с тем, откуда тестируют приложение:
--     e1 Бахор Бейкери    — пекарня, открыта, два бокса
--     e2 Кофейня Бариста   — кафе, работает через полночь, два бокса
--     e3 Магнум Шымкент    — супермаркет без боксов (должен всё равно быть на карте)
--     e4 Сладкая жизнь     — кондитерская, открыта только утром: большую часть
--                            дня закрыта, но с боксом (плашка «закрыто», бокс виден)
--   Алматы:
--     e5 Плов Центр        — ресторан без боксов
-- У заведений нет своих аккаунтов: keycloak_user_id — заглушки.
BEGIN;

INSERT INTO partners.partners
  (id, keycloak_user_id, foodsave_id, name, slug, city_id, status, address,
   latitude, longitude, geo_point, locale, is_active, logo_url, rating_cached, rating_count, created_at, updated_at)
VALUES
  ('d0d00000-0000-0000-0000-0000000000e1', 'e0e00000-0000-0000-0000-0000000000e1', 'FS-100011',
   'Бахор Бейкери', 'bahor-bakery', 'd0d00000-0000-0000-0000-000000000003', 'ACTIVE',
   'ул. Байтурсынова 12, Шымкент', 42.52810000, 69.74020000,
   ST_SetSRID(ST_MakePoint(69.74020000, 42.52810000), 4326)::geography, 'ru', TRUE,
   'https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000001.webp', 4.80, 26,
   now() - interval '40 days', now()),
  ('d0d00000-0000-0000-0000-0000000000e2', 'e0e00000-0000-0000-0000-0000000000e2', 'FS-100012',
   'Кофейня Бариста', 'barista-coffee', 'd0d00000-0000-0000-0000-000000000003', 'ACTIVE',
   'пр. Тауке хана 45, Шымкент', 42.52490000, 69.73500000,
   ST_SetSRID(ST_MakePoint(69.73500000, 42.52490000), 4326)::geography, 'ru', TRUE,
   'https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000002.webp', 4.60, 14,
   now() - interval '25 days', now()),
  ('d0d00000-0000-0000-0000-0000000000e3', 'e0e00000-0000-0000-0000-0000000000e3', 'FS-100013',
   'Магнум Шымкент', 'magnum-shymkent', 'd0d00000-0000-0000-0000-000000000003', 'ACTIVE',
   'ул. Жибек жолы 3, Шымкент', 42.53020000, 69.74550000,
   ST_SetSRID(ST_MakePoint(69.74550000, 42.53020000), 4326)::geography, 'ru', TRUE,
   'https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000003.webp', 4.20, 9,
   now() - interval '60 days', now()),
  ('d0d00000-0000-0000-0000-0000000000e4', 'e0e00000-0000-0000-0000-0000000000e4', 'FS-100014',
   'Сладкая жизнь', 'sladkaya-zhizn', 'd0d00000-0000-0000-0000-000000000003', 'ACTIVE',
   'ул. Казыбек би 20, Шымкент', 42.52300000, 69.74200000,
   ST_SetSRID(ST_MakePoint(69.74200000, 42.52300000), 4326)::geography, 'ru', TRUE,
   'https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000004.webp', 4.90, 31,
   now() - interval '90 days', now()),
  ('d0d00000-0000-0000-0000-0000000000e5', 'e0e00000-0000-0000-0000-0000000000e5', 'FS-100015',
   'Плов Центр', 'plov-center', 'd0d00000-0000-0000-0000-000000000001', 'ACTIVE',
   'ул. Панфилова 98, Алматы', 43.23800000, 76.94500000,
   ST_SetSRID(ST_MakePoint(76.94500000, 43.23800000), 4326)::geography, 'ru', TRUE,
   'https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000005.webp', 4.40, 18,
   now() - interval '10 days', now())
ON CONFLICT (id) DO UPDATE SET
  name = EXCLUDED.name, address = EXCLUDED.address,
  latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude, geo_point = EXCLUDED.geo_point,
  status = 'ACTIVE', is_active = TRUE, logo_url = EXCLUDED.logo_url, updated_at = now();

-- Виды заведений. Категории блюд (выпечка, десерты) — у боксов, не здесь.
INSERT INTO partners.partner_categories (partner_id, category_slug) VALUES
  ('d0d00000-0000-0000-0000-0000000000e1', 'bakery'),
  ('d0d00000-0000-0000-0000-0000000000e2', 'cafe'),
  ('d0d00000-0000-0000-0000-0000000000e3', 'supermarket'),
  ('d0d00000-0000-0000-0000-0000000000e4', 'confectionery'),
  ('d0d00000-0000-0000-0000-0000000000e5', 'restaurant')
ON CONFLICT DO NOTHING;

INSERT INTO partners.partner_availability (partner_id, accepting_orders, updated_at)
SELECT id, TRUE, now() FROM partners.partners WHERE id::text LIKE 'd0d00000-0000-0000-0000-0000000000e%'
ON CONFLICT (partner_id) DO UPDATE SET accepting_orders = TRUE, temp_close_until = NULL;

INSERT INTO partners.partner_hours (partner_id, day_of_week, working, open_time, close_time)
SELECT t.pid, d.dow, TRUE, t.open_t, t.close_t
FROM (VALUES
  ('d0d00000-0000-0000-0000-0000000000e1'::uuid, '07:00'::time, '23:30'::time),
  -- Через полночь: 08:00 → 02:00.
  ('d0d00000-0000-0000-0000-0000000000e2'::uuid, '08:00'::time, '02:00'::time),
  ('d0d00000-0000-0000-0000-0000000000e3'::uuid, '08:00'::time, '24:00'::time),
  -- Только утро: большую часть дня — «Закрыто · откроется завтра в 09:00».
  ('d0d00000-0000-0000-0000-0000000000e4'::uuid, '09:00'::time, '12:00'::time),
  ('d0d00000-0000-0000-0000-0000000000e5'::uuid, '11:00'::time, '23:00'::time)
) AS t(pid, open_t, close_t)
CROSS JOIN generate_series(1, 7) AS d(dow)
ON CONFLICT (partner_id, day_of_week) DO UPDATE
  SET working = EXCLUDED.working, open_time = EXCLUDED.open_time, close_time = EXCLUDED.close_time;

-- Старым трём заведениям — тоже виды из справочника.
INSERT INTO partners.partner_categories (partner_id, category_slug) VALUES
  ('d0d00000-0000-0000-0000-0000000000a1', 'cafe'),
  ('d0d00000-0000-0000-0000-0000000000a2', 'bakery'),
  ('d0d00000-0000-0000-0000-0000000000a3', 'supermarket')
ON CONFLICT DO NOTHING;

COMMIT;
