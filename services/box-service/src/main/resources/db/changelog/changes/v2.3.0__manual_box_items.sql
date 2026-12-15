--liquibase formatted sql

--changeset foodsave:box-items-manual
-- Заведение без кассовой системы собирает бокс руками: у такой позиции нет
-- menu_item_id, только название, цена и количество.
ALTER TABLE boxes.box_items
    ALTER COLUMN menu_item_id DROP NOT NULL;
