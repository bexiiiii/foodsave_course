--liquibase formatted sql

--changeset foodsave:users-deleted-while-blocked
-- Удаление аккаунта и блокировка обе выключают запись (is_active = false). Чтобы возврат
-- удалённого аккаунта не снимал блокировку, запоминаем, была ли запись заблокирована
-- в момент удаления.
ALTER TABLE users.users ADD COLUMN IF NOT EXISTS deleted_while_blocked BOOLEAN NOT NULL DEFAULT FALSE;
