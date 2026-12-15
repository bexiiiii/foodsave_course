--liquibase formatted sql

--changeset foodsave:menu-items-extra-images
-- Дополнительные фото позиции меню (кроме основного image_url): партнёр может
-- загрузить несколько, первым остаётся image_url. Боксы из меню берут их все.
ALTER TABLE menu.menu_items
    ADD COLUMN IF NOT EXISTS extra_image_urls JSONB NOT NULL DEFAULT '[]'::jsonb;
