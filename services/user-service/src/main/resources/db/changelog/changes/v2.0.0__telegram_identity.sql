--liquibase formatted sql

--changeset foodsave:telegram-identity
-- Telegram identity is a trusted Keycloak claim, not analytics metadata.
ALTER TABLE users.users
    ADD COLUMN IF NOT EXISTS telegram_user_id VARCHAR(32);

CREATE UNIQUE INDEX IF NOT EXISTS uq_users_telegram_user_id
    ON users.users (telegram_user_id)
    WHERE telegram_user_id IS NOT NULL;
