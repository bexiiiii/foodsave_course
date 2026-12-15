-- База: foodsave_geo
--
-- Точки новых заведений (16-venues.sql). По ним работают /geo/partners/nearby
-- и пуш «Новый бокс рядом» подписчикам зон «Уведомить меня».
BEGIN;

INSERT INTO geo.partner_locations (partner_id, city_id, latitude, longitude, is_active, updated_at) VALUES
  ('d0d00000-0000-0000-0000-0000000000e1', 'd0d00000-0000-0000-0000-000000000003', 42.52810000, 69.74020000, TRUE, now()),
  ('d0d00000-0000-0000-0000-0000000000e2', 'd0d00000-0000-0000-0000-000000000003', 42.52490000, 69.73500000, TRUE, now()),
  ('d0d00000-0000-0000-0000-0000000000e3', 'd0d00000-0000-0000-0000-000000000003', 42.53020000, 69.74550000, TRUE, now()),
  ('d0d00000-0000-0000-0000-0000000000e4', 'd0d00000-0000-0000-0000-000000000003', 42.52300000, 69.74200000, TRUE, now()),
  ('d0d00000-0000-0000-0000-0000000000e5', 'd0d00000-0000-0000-0000-000000000001', 43.23800000, 76.94500000, TRUE, now())
ON CONFLICT (partner_id) DO UPDATE SET
  latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude, is_active = TRUE, updated_at = now();

COMMIT;
