-- База: foodsave_partners
--
-- Обложки и галереи заведений. Картинки лежат в бакете partner-images
-- (c0c…01xx — обложки), галерея добирается фото боксов этого заведения.
BEGIN;

UPDATE partners.partners p SET
    cover_url  = 'https://api.dev.foodsave.kz/api/v1/files/partner-images/' || c.cover || '.webp',
    photo_urls = c.photos::jsonb,
    updated_at = now()
FROM (VALUES
  ('d0d00000-0000-0000-0000-0000000000a1'::uuid, 'c0c00000-0000-0000-0000-000000000101',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000101.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/624316e6-4d34-40ca-a9f2-51766889adaa.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000003.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000a2'::uuid, 'c0c00000-0000-0000-0000-000000000102',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000102.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/7598f9e8-b963-4b82-abcd-0d926e7ef811.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000005.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000a3'::uuid, 'c0c00000-0000-0000-0000-000000000103',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000103.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/98f9293a-2d30-44d5-8f1d-6685c224bba2.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000009.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000e1'::uuid, 'c0c00000-0000-0000-0000-000000000104',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000104.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/aa1709e7-06fc-43b8-9375-496cf2418cbf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000001.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000e2'::uuid, 'c0c00000-0000-0000-0000-000000000105',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000105.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/85cc0bc4-840a-4bff-8a48-ace9532a206d.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000004.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000e3'::uuid, 'c0c00000-0000-0000-0000-000000000106',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000106.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000e4'::uuid, 'c0c00000-0000-0000-0000-000000000107',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000107.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/a77d8fc3-89a5-4855-a210-8057176bf6bf.webp","https://api.dev.foodsave.kz/api/v1/files/box-images/b0b00000-0000-0000-0000-000000000007.webp"]'),
  ('d0d00000-0000-0000-0000-0000000000e5'::uuid, 'c0c00000-0000-0000-0000-000000000108',
   '["https://api.dev.foodsave.kz/api/v1/files/partner-images/c0c00000-0000-0000-0000-000000000108.webp"]')
) AS c(id, cover, photos)
WHERE p.id = c.id;

COMMIT;
