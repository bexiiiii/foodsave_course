--liquibase formatted sql

--changeset foodsave:geo-city-centers
-- Центр города: по нему админка строит карту и относит покупателя без
-- выбранного города к ближайшему.
ALTER TABLE geo.cities ADD COLUMN IF NOT EXISTS center_latitude DOUBLE PRECISION;
ALTER TABLE geo.cities ADD COLUMN IF NOT EXISTS center_longitude DOUBLE PRECISION;

UPDATE geo.cities c
SET center_latitude = v.lat,
    center_longitude = v.lng
FROM (VALUES
    ('Алматы', 43.238293, 76.945465),
    ('Астана', 51.128207, 71.430411),
    ('Шымкент', 42.341685, 69.590101),
    ('Караганда', 49.806406, 73.085485)
) AS v(name_ru, lat, lng)
WHERE c.name_ru = v.name_ru
  AND c.center_latitude IS NULL;
