--liquibase formatted sql

--changeset foodsave:partner-hours-wall-clock
-- Часы работы, записанные через partner-service, лежали со сдвигом −5 ч: Hibernate с
-- jdbc.time_zone=UTC переводил LocalTime из Asia/Almaty в UTC (08:00 → 03:00). Теперь
-- поля пишутся как есть (WallClockTimeConverter); здесь — однократная поправка старых строк.
-- Заведения из мини-аппа (id 00000000-0000-0000-0001-…) пишет синхронизация напрямую в SQL,
-- у них время верное — их не трогаем.
UPDATE partners.partner_hours
   SET open_time  = open_time  + interval '5 hours',
       close_time = close_time + interval '5 hours'
 WHERE partner_id::text NOT LIKE '00000000-0000-0000-0001-%';

UPDATE partners.partner_holidays
   SET open_time  = open_time  + interval '5 hours',
       close_time = close_time + interval '5 hours'
 WHERE partner_id::text NOT LIKE '00000000-0000-0000-0001-%'
   AND open_time IS NOT NULL;
