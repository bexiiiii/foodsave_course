--liquibase formatted sql

--changeset foodsave:cuisine-categories-extend
-- §15.1: extend cuisine-категории i18n+icon+ordering+visibility+parent.
ALTER TABLE partners.categories
    ADD COLUMN IF NOT EXISTS name_kz   VARCHAR(255),
    ADD COLUMN IF NOT EXISTS name_en   VARCHAR(255),
    ADD COLUMN IF NOT EXISTS icon_url  VARCHAR(500),
    ADD COLUMN IF NOT EXISTS sort_order INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS parent_slug VARCHAR(100),
    ADD COLUMN IF NOT EXISTS hidden    BOOLEAN NOT NULL DEFAULT FALSE;

-- Backfill i18n из исходного name для существующих сидов.
UPDATE partners.categories SET name_kz = name WHERE name_kz IS NULL;
UPDATE partners.categories SET name_en = name WHERE name_en IS NULL;

CREATE INDEX IF NOT EXISTS ix_categories_parent ON partners.categories(parent_slug);
CREATE INDEX IF NOT EXISTS ix_categories_sort   ON partners.categories(sort_order, slug);

--changeset foodsave:partner-categories-m2m
-- §15.1: M:N partner ↔ cuisine category. Single category_id остаётся для
-- обратной совместимости, новые партнёры заполняют обе стороны.
CREATE TABLE IF NOT EXISTS partners.partner_categories (
    partner_id     UUID NOT NULL REFERENCES partners.partners(id) ON DELETE CASCADE,
    category_slug  VARCHAR(100) NOT NULL REFERENCES partners.categories(slug) ON DELETE RESTRICT,
    PRIMARY KEY (partner_id, category_slug)
);
CREATE INDEX IF NOT EXISTS ix_partner_categories_slug ON partners.partner_categories(category_slug);

-- Backfill: переносим existing single category в M:N.
INSERT INTO partners.partner_categories (partner_id, category_slug)
SELECT p.id, c.slug
FROM partners.partners p
JOIN partners.categories c ON c.id = p.category_id
WHERE p.category_id IS NOT NULL
ON CONFLICT DO NOTHING;

--changeset foodsave:partner-brief-fields
-- §15.5 Brief: logo_url + rating snapshot (для лёгкой карточки без JOIN reviews).
ALTER TABLE partners.partners
    ADD COLUMN IF NOT EXISTS logo_url         VARCHAR(500),
    ADD COLUMN IF NOT EXISTS rating_cached    NUMERIC(3,2),
    ADD COLUMN IF NOT EXISTS rating_count     INTEGER NOT NULL DEFAULT 0;
