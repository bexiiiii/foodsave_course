-- База: foodsave_orders
--
-- Раньше при выдаче код заказа стирался, и у выданных заказов на экране
-- «Показать код» была ошибка. Теперь код остаётся (помечен как использованный);
-- выданным до этого изменения возвращаем код, чтобы их тоже было чем показать.
-- Выдать по такому коду ничего нельзя: поиск по коду смотрит только CONFIRMED/READY.
BEGIN;

UPDATE orders.orders
SET order_code = upper(substr(md5(id::text), 1, 6)),
    order_code_expires_at = coalesce(order_code_expires_at, pickup_window_end + interval '15 minutes'),
    updated_at = now()
WHERE status = 'COMPLETED' AND order_code IS NULL;

COMMIT;
