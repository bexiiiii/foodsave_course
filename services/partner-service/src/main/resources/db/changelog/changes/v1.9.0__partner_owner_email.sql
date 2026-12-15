--liquibase formatted sql

--changeset foodsave:partner-owner-email
-- Логин владельца, которого завёл администратор. Нужен, чтобы в карточке
-- заведения было видно, под каким email владелец входит в приложение.
ALTER TABLE partners.partners
    ADD COLUMN IF NOT EXISTS owner_email VARCHAR(255);
