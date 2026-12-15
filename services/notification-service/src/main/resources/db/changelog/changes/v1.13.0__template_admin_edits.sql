--liquibase formatted sql

--changeset foodsave:notification-template-admin-edits
-- Тексты пушей правит админ («Настройки → Тексты пушей»).
-- default_title/default_body — системный текст до первой правки: его можно
-- вернуть одной кнопкой, и по нему проверяется, что обязательные переменные
-- ({orderCode}, {boxTitle}…) не потерялись. Заполняется кодом при первой
-- правке, а не здесь: файлы миграций идут по алфавиту, и снимок в этой
-- миграции на чистой базе снял бы тексты до v1.4.0__human_texts.
-- admin_created — строка языка, которой не было в системе (админ добавил kz/en).
ALTER TABLE notifications.templates
    ADD COLUMN IF NOT EXISTS default_title   VARCHAR(500),
    ADD COLUMN IF NOT EXISTS default_body    TEXT,
    ADD COLUMN IF NOT EXISTS admin_created   BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS updated_by      UUID,
    ADD COLUMN IF NOT EXISTS updated_by_name VARCHAR(255);
