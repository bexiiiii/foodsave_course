-- База: foodsave_loyalty
--
-- Таблица очков была пустой: /loyalty/score создавал строку на лету при
-- первом заходе, поэтому все демо-аккаунты показывали 0 баллов, уровень
-- NEWCOMER и пустой список приглашённых.
--
-- user_id здесь — keycloak_id, а не id из user-service.
-- Уровень должен соответствовать баллам: NEWCOMER 0-99, ECO_HERO 100-499,
-- KEEPER 500-1999, LEGEND от 2000. Сервис пересчитывает его при начислении,
-- и рассинхрон в засеве вылезет на первом же заказе.
BEGIN;

INSERT INTO loyalty.user_scores
  (user_id, points, food_saved_grams, orders_completed, level, referral_code,
   referred_by, created_at, updated_at)
VALUES
  -- Основной демо-покупатель: он и есть пригласивший.
  ('b77d35a0-13af-43d4-8463-da2b75236a48',  1240, 18600, 14, 'KEEPER',   'U5D2NYT6', NULL,
   now() - interval '90 days', now()),
  ('8c519712-f7f1-428c-9271-8a484db96f6a',   470,  7200,  6, 'ECO_HERO', 'K7M4QW2P',
   'b77d35a0-13af-43d4-8463-da2b75236a48', now() - interval '40 days', now()),
  ('a807210e-8d4d-4fe4-901c-38f433c377ae',   180,  2400,  2, 'ECO_HERO', 'R3N8XT5B',
   'b77d35a0-13af-43d4-8463-da2b75236a48', now() - interval '21 days', now()),
  -- Приглашён, но заказов ещё нет: статус PENDING в /referral/invitees.
  ('d853efd7-6cd6-4842-8663-aa4d153e3a16',     0,     0,  0, 'NEWCOMER', 'B6V1ZC9D',
   'b77d35a0-13af-43d4-8463-da2b75236a48', now() - interval '5 days', now()),
  ('f578a921-2e3d-4712-8ed6-c8709760f732',  3120, 46800, 31, 'LEGEND',   'L9P2HS4A', NULL,
   now() - interval '180 days', now()),
  ('db4d9e61-0157-491c-999b-09cdd420a7f5',   640,  9600,  8, 'KEEPER',   'T4G7YU1E', NULL,
   now() - interval '60 days', now()),
  ('ee7e7c42-b0c7-4b2d-b10a-d776c98d687b',    90,  1200,  1, 'NEWCOMER', 'W2J5FK8N', NULL,
   now() - interval '14 days', now()),
  ('6d4f0a1e-9550-4a0b-bfd2-fdaf94867c25',   210,  3000,  3, 'ECO_HERO', 'Q8D3RM6C', NULL,
   now() - interval '30 days', now())
ON CONFLICT (user_id) DO UPDATE SET
  points = EXCLUDED.points,
  food_saved_grams = EXCLUDED.food_saved_grams,
  orders_completed = EXCLUDED.orders_completed,
  level = EXCLUDED.level,
  referred_by = EXCLUDED.referred_by,
  updated_at = now();

-- История начислений: экран «Мои баллы» и админская выгрузка.
INSERT INTO loyalty.score_events (id, user_id, order_id, delta_points, reason, created_at)
SELECT gen_random_uuid(), 'b77d35a0-13af-43d4-8463-da2b75236a48'::uuid, NULL,
       e.pts, e.reason, now() - (e.days || ' days')::interval
FROM (VALUES
  ( 90, 'ORDER_COMPLETED',  2),
  ( 90, 'ORDER_COMPLETED',  9),
  (200, 'REFERRAL_BONUS',  18),
  ( 90, 'ORDER_COMPLETED', 27)
) AS e(pts, reason, days)
WHERE NOT EXISTS (
  SELECT 1 FROM loyalty.score_events
  WHERE user_id = 'b77d35a0-13af-43d4-8463-da2b75236a48'
);

COMMIT;
