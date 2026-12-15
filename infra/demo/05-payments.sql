-- База: foodsave_payments
--
-- Финансы кабинета: /partners/me/transactions, баланс и выплаты.
-- Проводки были только у одного заведения и только двух типов, поэтому
-- фильтр по типу операции проверить было не на чем.
BEGIN;

INSERT INTO payments.partner_ledger
  (id, partner_id, entry_type, amount, direction, related_order_id,
   related_payment_id, related_payout_id, available_at, created_at, note)
SELECT e.id::uuid, e.partner_id::uuid, e.etype, e.amount, e.dir,
       NULL, NULL, NULL,
       now() - (e.days || ' days')::interval + interval '3 days',
       now() - (e.days || ' days')::interval, e.note
FROM (VALUES
  ('d0d00000-0000-0000-0000-0000000001e1','d0d00000-0000-0000-0000-0000000000a2','ORDER_CREDIT',  2400.00,'C', 9,'Хлебный бокс ×2'),
  ('d0d00000-0000-0000-0000-0000000001e2','d0d00000-0000-0000-0000-0000000000a2','ORDER_CREDIT',  1800.00,'C', 7,'Сладкий бокс'),
  ('d0d00000-0000-0000-0000-0000000001e3','d0d00000-0000-0000-0000-0000000000a2','FEE',            420.00,'D', 7,'Комиссия платформы 10%'),
  ('d0d00000-0000-0000-0000-0000000001e4','d0d00000-0000-0000-0000-0000000000a2','ORDER_CREDIT',  3200.00,'C', 4,'Хлебный бокс ×3'),
  ('d0d00000-0000-0000-0000-0000000001e5','d0d00000-0000-0000-0000-0000000000a2','REFUND_DEBIT',  1600.00,'D', 3,'Возврат: заказ отменён заведением'),
  ('d0d00000-0000-0000-0000-0000000001e6','d0d00000-0000-0000-0000-0000000000a2','PAYOUT_DEBIT',  4200.00,'D', 1,'Выплата на счёт KZ***4471'),
  ('d0d00000-0000-0000-0000-0000000001e7','d0d00000-0000-0000-0000-0000000000a3','ORDER_CREDIT',  2900.00,'C',11,'Овощной сюрприз ×2'),
  ('d0d00000-0000-0000-0000-0000000001e8','d0d00000-0000-0000-0000-0000000000a3','ORDER_CREDIT',  4100.00,'C', 6,'Готовый ужин ×3'),
  ('d0d00000-0000-0000-0000-0000000001e9','d0d00000-0000-0000-0000-0000000000a3','FEE',            700.00,'D', 6,'Комиссия платформы 10%'),
  ('d0d00000-0000-0000-0000-0000000001ea','d0d00000-0000-0000-0000-0000000000a3','ADJUSTMENT',     500.00,'C', 2,'Компенсация за сбой кассы'),
  -- Свежая проводка: available_at ещё впереди, значит pending = true.
  ('d0d00000-0000-0000-0000-0000000001eb','d0d00000-0000-0000-0000-0000000000a1','ORDER_CREDIT',  1950.00,'C', 1,'Кофе-бокс вечерний ×2'),
  ('d0d00000-0000-0000-0000-0000000001ec','d0d00000-0000-0000-0000-0000000000a1','REFUND_DEBIT',   950.00,'D', 2,'Возврат покупателю')
) AS e(id, partner_id, etype, amount, dir, days, note)
ON CONFLICT (id) DO NOTHING;

-- Реквизиты для выплат: экран «Счёт для выплат» в кабинете.
INSERT INTO payments.partner_payout_accounts
  (id, partner_id, bank_name, iban, bin, beneficiary, currency, is_verified, created_at, updated_at)
VALUES
  ('d0d00000-0000-0000-0000-0000000002a2','d0d00000-0000-0000-0000-0000000000a2',
   'Kaspi Bank','KZ86125KZT5004471234','990101300123','TOO PEKARNYA NA ABAYA','KZT', TRUE, now(), now()),
  -- Непроверенный счёт: кабинет должен показывать статус «на проверке».
  ('d0d00000-0000-0000-0000-0000000002a3','d0d00000-0000-0000-0000-0000000000a3',
   'Halyk Bank','KZ12009KZT7712345678','010203400456','TOO GREEN MARKET','KZT', FALSE, now(), now())
-- Счёт у заведения ровно один — конфликт ловим по partner_id, а не по id.
ON CONFLICT (partner_id) DO UPDATE SET
  bank_name = EXCLUDED.bank_name, iban = EXCLUDED.iban, bin = EXCLUDED.bin,
  beneficiary = EXCLUDED.beneficiary, is_verified = EXCLUDED.is_verified,
  updated_at = now();

COMMIT;
