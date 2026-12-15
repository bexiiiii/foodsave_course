-- База: foodsave_loyalty
--
-- Промокоды для проверки POST /api/v1/loyalty/promo/apply — по одному
-- на каждый исход: сработал, мало суммы, истёк, закончился, чужое заведение.
BEGIN;

INSERT INTO loyalty.promocodes
  (id, code, type, value, min_order_amount, max_uses, uses_count, valid_from, valid_to, partner_id, is_active, created_at)
VALUES
  -- Работает всегда: минус 10%.
  ('d0d00000-0000-0000-0000-0000000001a1', 'FOODSAVE10', 'PERCENTAGE', 10, NULL, NULL, 0,
   now() - interval '30 days', now() + interval '365 days', NULL, TRUE, now()),
  -- Минус 500 ₸ от 1500 ₸.
  ('d0d00000-0000-0000-0000-0000000001a2', 'WELCOME500', 'FIXED', 500, 1500, 1000, 12,
   now() - interval '30 days', now() + interval '180 days', NULL, TRUE, now()),
  -- Только в Coffee Original: минус 20%.
  ('d0d00000-0000-0000-0000-0000000001a3', 'COFFEE20', 'PERCENTAGE', 20, NULL, NULL, 0,
   now() - interval '7 days', now() + interval '90 days', 'd0d00000-0000-0000-0000-0000000000a1', TRUE, now()),
  -- Бокс в подарок — лимит 5, уже потрачены все.
  ('d0d00000-0000-0000-0000-0000000001a4', 'FREEBOX', 'FREE_BOX', 0, NULL, 5, 5,
   now() - interval '30 days', now() + interval '30 days', NULL, TRUE, now()),
  -- Истёкший.
  ('d0d00000-0000-0000-0000-0000000001a5', 'SUMMER2026', 'PERCENTAGE', 15, NULL, NULL, 40,
   now() - interval '90 days', now() - interval '1 day', NULL, TRUE, now()),
  -- Минус 300 ₸ в шымкентской пекарне.
  ('d0d00000-0000-0000-0000-0000000001a6', 'BAHOR300', 'FIXED', 300, 800, NULL, 0,
   now() - interval '1 day', now() + interval '60 days', 'd0d00000-0000-0000-0000-0000000000e1', TRUE, now())
ON CONFLICT (code) DO UPDATE SET
  type = EXCLUDED.type, value = EXCLUDED.value, min_order_amount = EXCLUDED.min_order_amount,
  max_uses = EXCLUDED.max_uses, uses_count = EXCLUDED.uses_count,
  valid_from = EXCLUDED.valid_from, valid_to = EXCLUDED.valid_to,
  partner_id = EXCLUDED.partner_id, is_active = TRUE;

COMMIT;
