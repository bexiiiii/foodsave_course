--liquibase formatted sql

--changeset foodsave:menu-items-manual-overrides
-- Ручные правки позиций из кассы: синхронизация не трогает поля из locked_fields
-- (name,description,imageUrl,category,hidden). pos_* — последние значения из кассы,
-- чтобы «Вернуть из кассы» срабатывал сразу, без ожидания следующей синхронизации.
ALTER TABLE menu.menu_items
    ADD COLUMN locked_fields   VARCHAR(255) NOT NULL DEFAULT '',
    ADD COLUMN pos_name        VARCHAR(255),
    ADD COLUMN pos_description TEXT,
    ADD COLUMN pos_image_url   VARCHAR(500),
    ADD COLUMN pos_hidden      BOOLEAN;
