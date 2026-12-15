-- База: foodsave_geo
--
-- Точки заведений Астаны (24-astana-venues.sql): карта, «рядом» и пуши зон.
BEGIN;

INSERT INTO geo.partner_locations (partner_id, city_id, latitude, longitude, is_active, updated_at) VALUES
  ('d0d00000-0000-0000-0000-0000000000f1', 'd0d00000-0000-0000-0000-000000000002', 51.12660000, 71.42870000, TRUE, now()),
  ('d0d00000-0000-0000-0000-0000000000f2', 'd0d00000-0000-0000-0000-000000000002', 51.13250000, 71.40360000, TRUE, now()),
  ('d0d00000-0000-0000-0000-0000000000f3', 'd0d00000-0000-0000-0000-000000000002', 51.12760000, 71.42500000, TRUE, now()),
  ('d0d00000-0000-0000-0000-0000000000f4', 'd0d00000-0000-0000-0000-000000000002', 51.12190000, 71.43020000, TRUE, now()),
  ('d0d00000-0000-0000-0000-0000000000f5', 'd0d00000-0000-0000-0000-000000000002', 51.16530000, 71.43090000, TRUE, now())
ON CONFLICT (partner_id) DO UPDATE SET
  city_id = EXCLUDED.city_id, latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude,
  is_active = TRUE, updated_at = now();

COMMIT;
