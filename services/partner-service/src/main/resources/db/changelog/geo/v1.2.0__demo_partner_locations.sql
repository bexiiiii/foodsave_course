--liquibase formatted sql

--changeset foodsave:geo-demo-partner-locations
INSERT INTO geo.partner_locations (partner_id, city_id, latitude, longitude, is_active)
SELECT v.partner_id, c.id, v.latitude, v.longitude, TRUE
FROM (VALUES
    ('d0d00000-0000-0000-0000-0000000000a1'::uuid, 'Алматы', 43.23894900::numeric, 76.88970900::numeric),
    ('d0d00000-0000-0000-0000-0000000000a2'::uuid, 'Алматы', 43.24010000::numeric, 76.91500000::numeric),
    ('d0d00000-0000-0000-0000-0000000000a3'::uuid, 'Астана', 51.16050000::numeric, 71.47040000::numeric)
) AS v(partner_id, city_name, latitude, longitude)
JOIN geo.cities c ON c.name_ru = v.city_name
ON CONFLICT (partner_id) DO UPDATE
SET city_id = EXCLUDED.city_id,
    latitude = EXCLUDED.latitude,
    longitude = EXCLUDED.longitude,
    is_active = TRUE,
    updated_at = now();
