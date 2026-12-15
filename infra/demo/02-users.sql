-- База: foodsave_users
--
-- Заполняет то, что читают новые ручки профиля: /me/personal,
-- /me/location, /me/preferences, аватар. Без этого экраны показывают
-- пустые поля, а «Личные данные» — прочерки вместо имени.
BEGIN;

-- Имена и телефоны. Аккаунты, заведённые смоук-тестами, приходили
-- безымянными: у них в Keycloak нет ни имени, ни номера.
UPDATE users.users u SET
    first_name = coalesce(nullif(u.first_name, ''), d.first_name),
    last_name  = coalesce(nullif(u.last_name, ''),  d.last_name),
    phone      = coalesce(u.phone, d.phone),
    updated_at = now()
FROM (VALUES
  ('FS-KZ-000001','Айгерим','Сатпаева','+77011000001'),
  ('FS-KZ-000002','Данияр','Кенжебек','+77011000002'),
  ('FS-KZ-000003','Мадина','Турсынова','+77011000003'),
  ('FS-KZ-000004','Ерлан','Искаков','+77011000004'),
  ('FS-KZ-000005','Нурлан','Абдиров','+77011000005'),
  ('FS-KZ-000006','Жанна','Байсеитова','+77011000006'),
  ('FS-KZ-000007','Руслан','Сериков','+77011000007'),
  ('FS-KZ-000008','Тимур','Мукашев','+77011000008'),
  ('FS-KZ-000009','Гульнара','Касымова','+77011000009'),
  ('FS-KZ-000010','Олжас','Бекетов','+77011000010'),
  ('FS-KZ-000011','Индира','Смагулова','+77011000011')
) AS d(fsid, first_name, last_name, phone)
WHERE u.foodsave_id = d.fsid;

-- Аватары. Ключи фиксированные — файлы лежат в бакете user-avatars.
UPDATE users.users u SET avatar_url = a.url, updated_at = now()
FROM (
  SELECT foodsave_id,
         'https://api.dev.foodsave.kz/api/v1/files/user-avatars/a0a00000-0000-0000-0000-00000000000'
           || substr('123456789abc', ((row_number() OVER (ORDER BY created_at) - 1) % 12 + 1)::int, 1)
           || '.webp' AS url
  FROM users.users
) AS a(foodsave_id, url)
WHERE u.foodsave_id = a.foodsave_id AND u.avatar_url IS NULL;

-- Последнее местоположение: /me/location отдаёт null-поля, пока приложение
-- ни разу не прислало координаты, и экран «рядом с вами» стоит пустым.
UPDATE users.users u SET
    last_latitude = l.lat, last_longitude = l.lon, last_address = l.addr,
    last_city_id = 'd0d00000-0000-0000-0000-000000000001',
    location_updated_at = now() - (l.hours || ' hours')::interval,
    updated_at = now()
FROM (VALUES
  ('FS-KZ-000001', 43.238949, 76.889709, 'Алматы, пр. Абая 44', 2),
  ('FS-KZ-000002', 43.256300, 76.928600, 'Алматы, ул. Гоголя 86', 5),
  ('FS-KZ-000003', 43.222015, 76.851250, 'Алматы, мкр. Орбита-2, 15', 9),
  ('FS-KZ-000004', 43.244500, 76.940200, 'Алматы, пр. Достык 91', 26),
  ('FS-KZ-000005', 43.208700, 76.897400, 'Алматы, ул. Тимирязева 42', 31),
  ('FS-KZ-000006', 43.261100, 76.905300, 'Алматы, ул. Панфилова 98', 3),
  ('FS-KZ-000007', 43.229800, 76.955100, 'Алматы, ул. Сатпаева 90', 12),
  ('FS-KZ-000008', 43.199400, 76.874500, 'Алматы, мкр. Таугуль, 21', 48),
  ('FS-KZ-000009', 43.251200, 76.881900, 'Алматы, ул. Байзакова 280', 7),
  ('FS-KZ-000010', 43.234700, 76.912800, 'Алматы, пр. Аль-Фараби 77', 1),
  ('FS-KZ-000011', 43.246900, 76.869300, 'Алматы, ул. Розыбакиева 247', 4)
) AS l(fsid, lat, lon, addr, hours)
WHERE u.foodsave_id = l.fsid;

-- Пищевые предпочтения и радиус: экран «Предпочтения».
-- Значения строго из белого списка сервиса, иначе PUT вернёт 400.
UPDATE users.users u SET
    dietary_preferences = p.diet, favorite_categories = p.cats,
    max_distance_meters = p.dist, updated_at = now()
FROM (VALUES
  ('FS-KZ-000001', ARRAY['vegetarian'],              ARRAY['bakery','coffee'],     3000),
  ('FS-KZ-000002', ARRAY['halal'],                   ARRAY['ready','dessert'],     5000),
  ('FS-KZ-000003', ARRAY['vegan','gluten_free'],     ARRAY['vegetables','bakery'], 2000),
  ('FS-KZ-000004', ARRAY[]::text[],                  ARRAY['coffee'],              7000),
  ('FS-KZ-000005', ARRAY['lactose_free'],            ARRAY['dairy','bakery'],      4000),
  ('FS-KZ-000006', ARRAY['vegetarian','halal'],      ARRAY['ready','vegetables'],  6000),
  ('FS-KZ-000007', ARRAY['halal'],                   ARRAY['bakery'],              2500),
  ('FS-KZ-000009', ARRAY['vegan'],                   ARRAY['vegetables'],          8000),
  ('FS-KZ-000011', ARRAY['gluten_free'],             ARRAY['dessert','coffee'],    3500)
) AS p(fsid, diet, cats, dist)
WHERE u.foodsave_id = p.fsid;

-- Настройки уведомлений — экран «Уведомления» и тихие часы.
INSERT INTO users.notification_preferences
  (user_id, push_enabled, sms_enabled, email_enabled, geo_push_enabled,
   marketing_enabled, quiet_hours_start, quiet_hours_end, updated_at)
SELECT u.id, TRUE, FALSE, TRUE, TRUE,
       (row_number() OVER (ORDER BY u.created_at)) % 2 = 0,
       '23:00'::time, '08:00'::time, now()
FROM users.users u
ON CONFLICT (user_id) DO UPDATE SET
  push_enabled = EXCLUDED.push_enabled,
  geo_push_enabled = EXCLUDED.geo_push_enabled,
  quiet_hours_start = EXCLUDED.quiet_hours_start,
  quiet_hours_end = EXCLUDED.quiet_hours_end;

-- Избранное: и заведения, и боксы, чтобы экран не был одноцветным.
INSERT INTO users.user_favorites (id, user_id, target_type, target_id, created_at)
SELECT gen_random_uuid(), u.id, f.ttype, f.tid::uuid, now() - interval '1 day'
FROM users.users u
CROSS JOIN (VALUES
  ('PARTNER','d0d00000-0000-0000-0000-0000000000a1'),
  ('PARTNER','d0d00000-0000-0000-0000-0000000000a2'),
  ('BOX','d0d00000-0000-0000-0000-0000000000c2'),
  ('BOX','d0d00000-0000-0000-0000-0000000000c5')
) AS f(ttype, tid)
WHERE u.foodsave_id IN ('FS-KZ-000009','FS-KZ-000010','FS-KZ-000011')
ON CONFLICT DO NOTHING;

COMMIT;
