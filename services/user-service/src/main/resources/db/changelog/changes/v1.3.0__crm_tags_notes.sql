--liquibase formatted sql

--changeset foodsave:user-crm-tags
CREATE TABLE users.user_tags (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL,
    tag         VARCHAR(48) NOT NULL,        -- VIP, AT_RISK, NEW, CHURNED + произвольные
    tag_type    VARCHAR(8) NOT NULL DEFAULT 'MANUAL',  -- AUTO (RFM) / MANUAL
    created_by  UUID,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (user_id, tag)
);
CREATE INDEX ix_user_tags_user ON users.user_tags (user_id);
CREATE INDEX ix_user_tags_tag ON users.user_tags (tag);

--changeset foodsave:user-crm-notes
CREATE TABLE users.user_notes (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL,
    note        TEXT NOT NULL,
    author_id   UUID,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_user_notes_user ON users.user_notes (user_id, created_at DESC);
