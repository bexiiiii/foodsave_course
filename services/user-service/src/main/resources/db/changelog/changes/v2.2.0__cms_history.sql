--liquibase formatted sql

--changeset foodsave:user-cms-history
-- Юридические страницы правятся из админки: каждая опубликованная редакция
-- сохраняется, чтобы было видно, кто и когда что поменял, и можно было
-- вернуть прежний текст. Имя автора кладём рядом с id: админка показывает
-- «опубликовал …», не обращаясь в Keycloak.
ALTER TABLE users.cms_content
    ADD COLUMN IF NOT EXISTS updated_by_name VARCHAR(255);

CREATE TABLE IF NOT EXISTS users.cms_content_history (
    id              UUID PRIMARY KEY,
    content_id      UUID NOT NULL,
    content_key     VARCHAR(48) NOT NULL,
    locale          VARCHAR(5) NOT NULL,
    version         INTEGER NOT NULL,
    title           VARCHAR(255),
    body            TEXT NOT NULL,
    updated_by      UUID,
    updated_by_name VARCHAR(255),
    published_at    TIMESTAMPTZ NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_cms_history_key
    ON users.cms_content_history (content_key, locale, version DESC);
