--liquibase formatted sql

--changeset foodsave:orders-payment-method
-- Способ оплаты нужен уже самому заказу: при отмене наличного заказа нельзя
-- обещать возврат на карту — денег никто не брал.
ALTER TABLE orders.orders
    ADD COLUMN IF NOT EXISTS payment_method VARCHAR(16);
