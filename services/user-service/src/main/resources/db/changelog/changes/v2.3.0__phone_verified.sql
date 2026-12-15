--liquibase formatted sql

--changeset foodsave:users-phone-verified
-- Телефон, который покупатель вписал сам (после входа через Google/Apple), не подтверждён
-- SMS: по нему можно звонить и писать о заказе, но входить по нему нельзя — иначе можно
-- «занять» чужой номер. Все уже сохранённые номера пришли через вход по SMS или от админа.
ALTER TABLE users.users ADD COLUMN IF NOT EXISTS phone_verified BOOLEAN NOT NULL DEFAULT TRUE;
