-- База: foodsave_partners
--
-- Привязывает демо-заведения к реальным логинам в Keycloak. До этого в
-- keycloak_user_id стояли выдуманные d0d00000-…-f1/f2/f3, которых в Keycloak
-- нет, поэтому /partners/me отвечал «Partner not found: kc=…» на живой токен.
--
-- Значения передаёт seed.sh: id создаются при заведении логинов и в каждом
-- окружении свои.
BEGIN;

UPDATE partners.partners SET keycloak_user_id = :'coffee_kc'::uuid, updated_at = now()
WHERE id = 'd0d00000-0000-0000-0000-0000000000a1';

UPDATE partners.partners SET keycloak_user_id = :'bakery_kc'::uuid, updated_at = now()
WHERE id = 'd0d00000-0000-0000-0000-0000000000a2';

UPDATE partners.partners SET keycloak_user_id = :'market_kc'::uuid, updated_at = now()
WHERE id = 'd0d00000-0000-0000-0000-0000000000a3';

-- Приглашения сотрудников выдаёт владелец: invited_by должен указывать
-- на существующего человека, иначе список приглашений выглядит осиротевшим.
UPDATE partners.partner_staff s SET invited_by = p.keycloak_user_id
FROM partners.partners p WHERE s.partner_id = p.id;

COMMIT;
