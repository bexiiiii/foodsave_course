-- База: foodsave_advertising
--
-- Сторис с кнопками всех видов: на бокс, на заведение, на категорию.
-- Приложение открывает их по полю action (type + targetId).
BEGIN;

INSERT INTO advertising.stories
  (id, partner_id, title, subtitle, media_url, media_type, cta_text, deep_link, sort_order, status,
   starts_at, ends_at, created_by, created_at, updated_at)
VALUES
  ('d0d00000-0000-0000-0000-0000000000d4', 'd0d00000-0000-0000-0000-0000000000e1',
   'Бахор Бейкери в FoodSave', 'Свежая выпечка каждый вечер со скидкой до 55%',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/aa1709e7-06fc-43b8-9375-496cf2418cbf.webp', 'IMAGE',
   'К заведению', 'foodsave://partner/d0d00000-0000-0000-0000-0000000000e1', 4, 'ACTIVE',
   now() - interval '1 day', now() + interval '30 days', 'd0d00000-0000-0000-0000-0000000000f1', now(), now()),
  ('d0d00000-0000-0000-0000-0000000000d5', NULL,
   'Десерты за полцены', 'Торты, пирожные и чизкейки, которые не успели продать',
   'https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp', 'IMAGE',
   'Смотреть десерты', 'foodsave://category/dessert', 5, 'ACTIVE',
   now() - interval '1 day', now() + interval '30 days', 'd0d00000-0000-0000-0000-0000000000f1', now(), now())
ON CONFLICT (id) DO UPDATE SET
  title = EXCLUDED.title, subtitle = EXCLUDED.subtitle, media_url = EXCLUDED.media_url,
  cta_text = EXCLUDED.cta_text, deep_link = EXCLUDED.deep_link, status = 'ACTIVE',
  starts_at = EXCLUDED.starts_at, ends_at = EXCLUDED.ends_at, updated_at = now();

-- У старых сторис окно показа тоже продлеваем.
UPDATE advertising.stories SET ends_at = greatest(ends_at, now() + interval '30 days'), status = 'ACTIVE'
WHERE id::text LIKE 'd0d00000-%';

COMMIT;
