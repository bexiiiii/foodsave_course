--liquibase formatted sql

--changeset foodsave:partner-demo-addresses
UPDATE partners.partners
SET address = 'пр. Достык 12, Алматы', latitude = 43.23894900, longitude = 76.88970900,
    geo_point = ST_SetSRID(ST_MakePoint(76.88970900, 43.23894900), 4326)::geography,
    updated_at = now()
WHERE id = 'd0d00000-0000-0000-0000-0000000000a1';

UPDATE partners.partners
SET address = 'пр. Абая 44, Алматы', latitude = 43.24010000, longitude = 76.91500000,
    geo_point = ST_SetSRID(ST_MakePoint(76.91500000, 43.24010000), 4326)::geography,
    updated_at = now()
WHERE id = 'd0d00000-0000-0000-0000-0000000000a2';

UPDATE partners.partners
SET address = 'ул. Кунаева 8, Астана', latitude = 51.16050000, longitude = 71.47040000,
    geo_point = ST_SetSRID(ST_MakePoint(71.47040000, 51.16050000), 4326)::geography,
    updated_at = now()
WHERE id = 'd0d00000-0000-0000-0000-0000000000a3';
