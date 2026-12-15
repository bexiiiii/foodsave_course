-- База: foodsave_users. Демо-аккаунты, заведённые обычной регистрацией:
-- у них есть имя и почта, но экраны «Местоположение» и «Предпочтения»
-- пустые, пока приложение туда ничего не положило.
BEGIN;

UPDATE users.users SET
    -- Аккаунты, зарегистрированные до починки провижининга, остались без номера:
    -- gRPC-вызов в user-service отваливался по таймауту, а в JWT телефона нет.
    phone = coalesce(phone, '+77011000099'),
    avatar_url = coalesce(avatar_url,
      'https://api.dev.foodsave.kz/api/v1/files/user-avatars/a0a00000-0000-0000-0000-000000000001.webp'),
    last_latitude = 43.238949, last_longitude = 76.889709,
    last_address = 'Алматы, пр. Абая 44',
    last_city_id = 'd0d00000-0000-0000-0000-000000000001',
    location_updated_at = now() - interval '20 minutes',
    dietary_preferences = ARRAY['vegetarian','halal'],
    favorite_categories = ARRAY['bakery','coffee','ready'],
    max_distance_meters = 4000,
    updated_at = now()
WHERE email = 'demo@foodsave.kz';

UPDATE users.users SET
    phone = coalesce(phone, '+77011000098'),
    avatar_url = coalesce(avatar_url,
      'https://api.dev.foodsave.kz/api/v1/files/user-avatars/a0a00000-0000-0000-0000-000000000002.webp'),
    last_latitude = 43.256300, last_longitude = 76.928600,
    last_address = 'Алматы, ул. Гоголя 86',
    last_city_id = 'd0d00000-0000-0000-0000-000000000001',
    location_updated_at = now() - interval '2 hours',
    dietary_preferences = ARRAY['vegan'],
    favorite_categories = ARRAY['vegetables','dessert'],
    max_distance_meters = 6000,
    updated_at = now()
WHERE email = 'demo2@foodsave.kz';

INSERT INTO users.notification_preferences
  (user_id, push_enabled, sms_enabled, email_enabled, geo_push_enabled,
   marketing_enabled, quiet_hours_start, quiet_hours_end, updated_at)
SELECT id, TRUE, FALSE, TRUE, TRUE, TRUE, '23:00'::time, '08:00'::time, now()
FROM users.users WHERE email IN ('demo@foodsave.kz','demo2@foodsave.kz')
ON CONFLICT (user_id) DO NOTHING;

INSERT INTO users.user_favorites (id, user_id, target_type, target_id, created_at)
SELECT gen_random_uuid(), u.id, f.ttype, f.tid::uuid, now() - interval '3 hours'
FROM users.users u
CROSS JOIN (VALUES
  ('PARTNER','d0d00000-0000-0000-0000-0000000000a1'),
  ('PARTNER','d0d00000-0000-0000-0000-0000000000a3'),
  ('BOX','d0d00000-0000-0000-0000-0000000000c1'),
  ('BOX','d0d00000-0000-0000-0000-0000000000c3')
) AS f(ttype, tid)
WHERE u.email = 'demo@foodsave.kz'
ON CONFLICT ON CONSTRAINT uq_user_favorite DO NOTHING;

COMMIT;
