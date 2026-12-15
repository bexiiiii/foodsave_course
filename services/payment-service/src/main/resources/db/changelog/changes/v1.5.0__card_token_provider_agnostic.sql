--liquibase formatted sql

--changeset foodsave:saved-cards-rename-token
-- Эквайринг переехал с Paylink на FreedomPay, а таблица карт осталась от
-- старого провайдера: колонка называлась paylink_card_token и хранила его
-- card-bind токен. У FreedomPay токеном служит pg_recurring_profile, который
-- выдаётся только после успешной оплаты. Имя делаем нейтральным, чтобы оно
-- пережило и следующего провайдера.
ALTER TABLE payments.saved_cards RENAME COLUMN paylink_card_token TO provider_token;
ALTER TABLE payments.saved_cards RENAME CONSTRAINT uq_saved_card_token TO uq_saved_card_provider_token;

--changeset foodsave:saved-cards-provider-column
-- Токен без указания провайдера бесполезен: платить им можно только там,
-- где он выдан.
ALTER TABLE payments.saved_cards ADD COLUMN provider VARCHAR(32) NOT NULL DEFAULT 'freedompay';

--changeset foodsave:saved-cards-drop-paylink-rows
-- Записи от Paylink нерабочие: платить этими токенами больше нечем,
-- а показывать в списке карту, которой нельзя оплатить, — обман.
DELETE FROM payments.saved_cards WHERE provider_token LIKE 'paylink%' OR length(provider_token) < 8;
