--liquibase formatted sql

--changeset foodsave:menu-pos-categories
CREATE TABLE menu.pos_categories (
    id                   UUID PRIMARY KEY,
    partner_id           UUID NOT NULL,
    external_id          VARCHAR(128) NOT NULL,
    parent_external_id   VARCHAR(128),
    name                 VARCHAR(255) NOT NULL,
    sort_order           INTEGER NOT NULL DEFAULT 0,
    is_hidden            BOOLEAN NOT NULL DEFAULT FALSE,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_pos_category_partner_external UNIQUE (partner_id, external_id)
);
CREATE INDEX ix_pos_categories_partner ON menu.pos_categories (partner_id) WHERE is_hidden = FALSE;

--changeset foodsave:menu-items-rich-fields
ALTER TABLE menu.menu_items
    ADD COLUMN category_external_id VARCHAR(128),
    ADD COLUMN weight_grams         INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN calories_kcal        INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN is_hidden            BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX ix_menu_items_category_external
    ON menu.menu_items (partner_id, category_external_id)
    WHERE is_archived = FALSE;
