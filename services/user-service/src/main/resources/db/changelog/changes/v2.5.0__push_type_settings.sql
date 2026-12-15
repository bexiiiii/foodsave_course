--liquibase formatted sql

--changeset foodsave:users-push-type-settings
-- Настройки маркетинговых пушей по типам вместо одного выключателя «реклама»:
-- «Избранное» (любимое заведение выставило боксы), «Рядом» (уже есть: geo_push_enabled)
-- и «Акции» (возврат, напоминания, рассылки). По умолчанию включены: пуши получают
-- все, кто их не выключил. Старый marketing_enabled остаётся для выпущенных сборок
-- приложения — он включает и выключает «Избранное» и «Акции» разом.
ALTER TABLE users.notification_preferences
    ADD COLUMN IF NOT EXISTS favorites_push_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS promo_push_enabled BOOLEAN NOT NULL DEFAULT TRUE;
