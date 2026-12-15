--liquibase formatted sql

--changeset foodsave:user-cms-content
-- CMS-контент: privacy/terms/help/FAQ, многоязычный, версионируемый.
CREATE TABLE users.cms_content (
    id          UUID PRIMARY KEY,
    content_key VARCHAR(48) NOT NULL,        -- privacy, terms, help, faq, about
    locale      VARCHAR(5) NOT NULL DEFAULT 'ru',
    title       VARCHAR(255),
    body        TEXT NOT NULL,
    version     INTEGER NOT NULL DEFAULT 1,
    updated_by  UUID,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (content_key, locale)
);
