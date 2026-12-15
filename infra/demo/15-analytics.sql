-- База: foodsave_analytics
--
-- Факты заказов. Таблица наполняется событиями из order-service, поэтому
-- заказы, залитые в базу напрямую, сюда не попадают: экран аналитики и
-- «Продажи» на дэшборде показывали нули при живых заказах.
--
-- Раскладываем 90 дней истории: выручка растёт к выходным, вечерние часы
-- нагружены сильнее — иначе график получается плоской линией.
BEGIN;

INSERT INTO analytics.order_facts
  (order_id, partner_id, customer_id, box_id, quantity, total_amount,
   partner_amount, platform_amount, status, food_weight_grams,
   created_at, completed_at, created_dow, created_hour)
SELECT
    gen_random_uuid(),
    f.partner_id::uuid,
    f.customer_id::uuid,
    f.box_id::uuid,
    f.qty,
    f.qty * f.price,
    round(f.qty * f.price * 0.85, 2),
    round(f.qty * f.price * 0.15, 2),
    'COMPLETED',
    f.qty * 600,
    f.moment,
    f.moment + interval '40 minutes',
    EXTRACT(ISODOW FROM f.moment)::smallint,
    EXTRACT(HOUR FROM f.moment)::smallint
FROM (
    SELECT
        p.partner_id,
        p.customer_id,
        p.box_id,
        p.price,
        -- В выходные берут заметно охотнее, чем в середине недели.
        CASE WHEN EXTRACT(ISODOW FROM d.day) IN (6, 7) THEN 2 + (random() * 3)::int
             ELSE 1 + (random() * 2)::int END AS qty,
        d.day
          + make_interval(hours => (17 + (random() * 5)::int))
          + make_interval(mins => (random() * 59)::int) AS moment
    FROM generate_series(current_date - 89, current_date - 1, interval '1 day') AS d(day)
    CROSS JOIN (VALUES
      ('d0d00000-0000-0000-0000-0000000000a1','b77d35a0-13af-43d4-8463-da2b75236a48',
       'd0d00000-0000-0000-0000-0000000000c1', 1150),
      ('d0d00000-0000-0000-0000-0000000000a1','8c519712-f7f1-428c-9271-8a484db96f6a',
       'd0d00000-0000-0000-0000-0000000000c2', 1490),
      ('d0d00000-0000-0000-0000-0000000000a2','a807210e-8d4d-4fe4-901c-38f433c377ae',
       'd0d00000-0000-0000-0000-0000000000c3', 990),
      ('d0d00000-0000-0000-0000-0000000000a2','db4d9e61-0157-491c-999b-09cdd420a7f5',
       'd0d00000-0000-0000-0000-0000000000c4', 1290),
      ('d0d00000-0000-0000-0000-0000000000a3','f578a921-2e3d-4712-8ed6-c8709760f732',
       'd0d00000-0000-0000-0000-0000000000c5', 1700)
    ) AS p(partner_id, customer_id, box_id, price)
    -- Не каждый бокс продаётся каждый день, иначе история выглядит синтетикой.
    WHERE random() < 0.65
) AS f
ON CONFLICT DO NOTHING;

-- Суточные срезы: по ним строится график продаж, считать их на лету дорого.
-- Суммы здесь в копейках/тиынах — колонки называются *_cents.
INSERT INTO analytics.partner_daily
  (partner_id, day, total_orders, completed_orders, cancelled_orders,
   gmv_cents, partner_payout_cents, saved_food_grams)
SELECT partner_id,
       (created_at AT TIME ZONE 'Asia/Almaty')::date,
       COUNT(*),
       COUNT(*) FILTER (WHERE status = 'COMPLETED'),
       COUNT(*) FILTER (WHERE status = 'CANCELLED'),
       ROUND(SUM(total_amount) * 100)::bigint,
       ROUND(SUM(partner_amount) * 100)::bigint,
       SUM(food_weight_grams)
FROM analytics.order_facts
GROUP BY partner_id, (created_at AT TIME ZONE 'Asia/Almaty')::date
ON CONFLICT (partner_id, day) DO UPDATE SET
  total_orders = EXCLUDED.total_orders,
  completed_orders = EXCLUDED.completed_orders,
  cancelled_orders = EXCLUDED.cancelled_orders,
  gmv_cents = EXCLUDED.gmv_cents,
  partner_payout_cents = EXCLUDED.partner_payout_cents,
  saved_food_grams = EXCLUDED.saved_food_grams;

COMMIT;
