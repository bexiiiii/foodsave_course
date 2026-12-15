--liquibase formatted sql

--changeset foodsave:geo-notify-zone-address
-- Адрес центра зоны: в списке «Уведомить меня» показываем «ул. Панфилова 98»,
-- а не голые координаты.
ALTER TABLE geo.notify_subscriptions ADD COLUMN IF NOT EXISTS address VARCHAR(300);
