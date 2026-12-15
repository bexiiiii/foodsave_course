--liquibase formatted sql

--changeset foodsave:payments-provider-fee
-- Комиссия эквайринга: покупатель платит pg_amount, на счёт приходит
-- pg_net_amount, разница остаётся у провайдера. Доля партнёра считается
-- от полной суммы и не меняется — эквайринг платит платформа. Но без этой
-- колонки собственная маржа в отчётах завышена на размер комиссии.
ALTER TABLE payments.payments ADD COLUMN provider_fee NUMERIC(12,2);

COMMENT ON COLUMN payments.payments.provider_fee IS
    'Удержано эквайером: pg_amount - pg_net_amount. NULL — провайдер не сообщил.';
