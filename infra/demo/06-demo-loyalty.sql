-- База: foodsave_loyalty. Ожидает переменную :demo_kc — keycloak_id аккаунта
-- demo@foodsave.kz. Он заводится обычной регистрацией, поэтому id у каждого
-- окружения свой и зашивать его в файл нельзя; seed.sh достаёт его из
-- user-service и передаёт через -v.
--
-- Смысл файла: демо-логин должен показывать заполненные экраны — баллы,
-- уровень и список приглашённых, а не нули новичка.
BEGIN;

INSERT INTO loyalty.user_scores
  (user_id, points, food_saved_grams, orders_completed, level, referral_code,
   referred_by, created_at, updated_at)
VALUES (:'demo_kc', 1240, 18600, 14, 'KEEPER', 'DEMO2026', NULL,
        now() - interval '120 days', now())
ON CONFLICT (user_id) DO UPDATE SET
  points = EXCLUDED.points, food_saved_grams = EXCLUDED.food_saved_grams,
  orders_completed = EXCLUDED.orders_completed, level = EXCLUDED.level,
  referral_code = EXCLUDED.referral_code, updated_at = now();

-- Приглашённые: двое с заказами (COMPLETED) и один без (PENDING).
UPDATE loyalty.user_scores SET referred_by = :'demo_kc', updated_at = now()
WHERE user_id IN (
  '8c519712-f7f1-428c-9271-8a484db96f6a',
  'a807210e-8d4d-4fe4-901c-38f433c377ae',
  'd853efd7-6cd6-4842-8663-aa4d153e3a16'
);

INSERT INTO loyalty.score_events (id, user_id, order_id, delta_points, reason, created_at)
SELECT gen_random_uuid(), :'demo_kc', NULL, e.pts, e.reason,
       now() - (e.days || ' days')::interval
FROM (VALUES
  ( 90, 'ORDER_COMPLETED',  1),
  ( 90, 'ORDER_COMPLETED',  6),
  (200, 'REFERRAL_BONUS',  12),
  ( 90, 'ORDER_COMPLETED', 20),
  (200, 'REFERRAL_BONUS',  33)
) AS e(pts, reason, days)
WHERE NOT EXISTS (SELECT 1 FROM loyalty.score_events WHERE user_id = :'demo_kc');

COMMIT;
