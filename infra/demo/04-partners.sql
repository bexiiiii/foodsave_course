-- База: foodsave_partners
--
-- Сотрудники заведения. Таблица была пустой, поэтому раздел «Сотрудники»
-- в кабинете партнёра показывал пустой список, а вместе с ним нечем было
-- проверить новые поля foodsaveId/email/phone в StaffResponse.
--
-- Роль — строго из enum PartnerStaff.Role: PARTNER_OWNER / PARTNER_MANAGER /
-- PARTNER_STAFF. Любое другое значение роняет весь список в 400.
--
-- keycloak_user_id должен существовать в user-service — иначе контакты
-- в списке придут пустыми: partner-service тянет их по gRPC.
BEGIN;

INSERT INTO partners.partner_staff
  (id, partner_id, keycloak_user_id, role, is_active, invited_by, invited_at)
VALUES
  ('d0d00000-0000-0000-0000-0000000000b1',
   'd0d00000-0000-0000-0000-0000000000a1',
   '9e26021d-40db-43b8-a5ad-4f21904710b5', 'PARTNER_MANAGER', TRUE,
   'd0d00000-0000-0000-0000-0000000000f1', now() - interval '60 days'),
  ('d0d00000-0000-0000-0000-0000000000b2',
   'd0d00000-0000-0000-0000-0000000000a1',
   'd8b09f92-cb98-4d06-89fc-532aff68c6a8', 'PARTNER_STAFF', TRUE,
   'd0d00000-0000-0000-0000-0000000000f1', now() - interval '45 days'),
  -- Уволенный сотрудник: список должен уметь показывать неактивных.
  ('d0d00000-0000-0000-0000-0000000000b3',
   'd0d00000-0000-0000-0000-0000000000a1',
   'ee7e7c42-b0c7-4b2d-b10a-d776c98d687b', 'PARTNER_STAFF', FALSE,
   'd0d00000-0000-0000-0000-0000000000f1', now() - interval '120 days'),
  ('d0d00000-0000-0000-0000-0000000000b4',
   'd0d00000-0000-0000-0000-0000000000a2',
   '6d4f0a1e-9550-4a0b-bfd2-fdaf94867c25', 'PARTNER_MANAGER', TRUE,
   'd0d00000-0000-0000-0000-0000000000f2', now() - interval '30 days'),
  ('d0d00000-0000-0000-0000-0000000000b5',
   'd0d00000-0000-0000-0000-0000000000a3',
   'a807210e-8d4d-4fe4-901c-38f433c377ae', 'PARTNER_STAFF', TRUE,
   'd0d00000-0000-0000-0000-0000000000f3', now() - interval '15 days')
ON CONFLICT (id) DO UPDATE SET
  role = EXCLUDED.role, is_active = EXCLUDED.is_active;

-- Часы работы: /partners/{id}/brief собирает из них workingHours и openNow.
INSERT INTO partners.partner_hours (partner_id, day_of_week, working, open_time, close_time)
SELECT p.id, d.dow,
       -- Green Market по воскресеньям закрыт: openNow должен уметь быть false.
       NOT (p.id = 'd0d00000-0000-0000-0000-0000000000a3' AND d.dow = 7),
       t.open_t, t.close_t
FROM (VALUES
  ('d0d00000-0000-0000-0000-0000000000a1'::uuid, '09:00'::time, '24:00'::time),
  ('d0d00000-0000-0000-0000-0000000000a2'::uuid, '08:00'::time, '22:00'::time),
  ('d0d00000-0000-0000-0000-0000000000a3'::uuid, '10:00'::time, '23:00'::time)
) AS t(pid, open_t, close_t)
JOIN partners.partners p ON p.id = t.pid
CROSS JOIN generate_series(1, 7) AS d(dow)
ON CONFLICT (partner_id, day_of_week) DO UPDATE
  SET working = EXCLUDED.working,
      open_time = EXCLUDED.open_time,
      close_time = EXCLUDED.close_time;

COMMIT;
